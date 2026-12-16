package ro.tuc.ds.support.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ro.tuc.ds.support.config.Json;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * AI-driven customer support: asks an external LLM for an answer when no rule matched. Two wire formats are supported,
 * both over plain HTTPS (no SDK):
 * <ul>
 *   <li>{@code gemini}: Google Gemini {@code generateContent}</li>
 *   <li>{@code openai}: any OpenAI-compatible {@code /chat/completions} API (OpenAI, Mistral, Hugging Face router, ...),
 *       selected with {@code LLM_BASE_URL}</li>
 * </ul>
 * Without {@code LLM_API_KEY} the client is disabled and the Customer Support service falls back to the administrator.
 */
@Component
public class LlmClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(LlmClient.class);

    static final String SYSTEM_PROMPT = "You are the customer support assistant of an Energy Management System web application. "
            + "Clients use it to see their smart energy meters (devices), look at hourly energy consumption charts (kWh) "
            + "and receive overconsumption alerts when a device exceeds its maximum hourly consumption. Devices, users and "
            + "limits can only be changed by an administrator. Answer briefly (at most three sentences), politely and in the "
            + "language of the user. Never invent data about the user's devices or account. If you do not know the answer or "
            + "it needs an account change, say that an administrator will follow up in this chat.";

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String provider;
    private final String apiKey;
    private final String model;
    private final String baseUrl;

    public LlmClient(@Value("${app.llm.provider}") String provider,
                     @Value("${app.llm.api-key}") String apiKey,
                     @Value("${app.llm.model}") String model,
                     @Value("${app.llm.base-url}") String baseUrl) {
        this.provider = provider == null ? "gemini" : provider.trim().toLowerCase();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        boolean gemini = isGemini();
        this.model = model == null || model.isBlank() ? (gemini ? "gemini-2.5-flash" : "gpt-4o-mini") : model.trim();
        this.baseUrl = stripSlash(baseUrl == null || baseUrl.isBlank()
                ? (gemini ? "https://generativelanguage.googleapis.com" : "https://api.openai.com/v1") : baseUrl.trim());
        LOGGER.info("[llm] AI-driven support {} (provider {}, model {})", enabled() ? "ENABLED" : "disabled (no LLM_API_KEY)",
                this.provider, this.model);
    }

    public boolean enabled() {
        return !apiKey.isEmpty();
    }

    private boolean isGemini() {
        return "gemini".equals(provider);
    }

    /** @return the generated answer, or empty if the service is disabled or the call failed */
    public Optional<String> complete(List<Turn> history, String userMessage) {
        if (!enabled()) {
            return Optional.empty();
        }
        try {
            HttpRequest request = isGemini() ? geminiRequest(history, userMessage) : openAiRequest(history, userMessage);
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                LOGGER.warn("[llm] {} answered HTTP {}: {}", provider, response.statusCode(), abbreviate(response.body()));
                return Optional.empty();
            }
            String text = isGemini() ? parseGemini(response.body()) : parseOpenAi(response.body());
            return text == null || text.isBlank() ? Optional.empty() : Optional.of(text.strip());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            LOGGER.warn("[llm] request failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ Gemini
    private HttpRequest geminiRequest(List<Turn> history, String userMessage) {
        List<Object> contents = new ArrayList<>();
        // Gemini wants alternating user/model turns: consecutive turns of the same author are merged
        List<Turn> all = new ArrayList<>(history);
        all.add(new Turn(true, userMessage));
        Boolean lastUser = null;
        StringBuilder text = new StringBuilder();
        for (Turn t : all) {
            if (lastUser != null && lastUser != t.fromUser()) {
                contents.add(geminiContent(lastUser, text.toString()));
                text.setLength(0);
            }
            if (text.length() > 0) {
                text.append('\n');
            }
            text.append(t.text());
            lastUser = t.fromUser();
        }
        contents.add(geminiContent(lastUser, text.toString()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("system_instruction", Map.of("parts", List.of(Map.of("text", SYSTEM_PROMPT))));
        body.put("contents", contents);
        body.put("generationConfig", Map.of("maxOutputTokens", 1024, "temperature", 0.4));
        return HttpRequest.newBuilder(URI.create(baseUrl + "/v1beta/models/" + model + ":generateContent"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)          // header instead of ?key=, so the key never reaches a URL log
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)))
                .build();
    }

    private static Map<String, Object> geminiContent(boolean fromUser, String text) {
        return Map.of("role", fromUser ? "user" : "model", "parts", List.of(Map.of("text", text)));
    }

    @SuppressWarnings("unchecked")
    private static String parseGemini(String json) {
        Map<String, Object> root = Json.read(json, Map.class);
        List<Object> candidates = (List<Object>) root.get("candidates");
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        Map<String, Object> content = (Map<String, Object>) ((Map<String, Object>) candidates.get(0)).get("content");
        if (content == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        List<Object> parts = (List<Object>) content.get("parts");
        if (parts != null) {
            for (Object part : parts) {
                Object t = ((Map<String, Object>) part).get("text");
                if (t != null) {
                    sb.append(t);
                }
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ OpenAI-compatible
    private HttpRequest openAiRequest(List<Turn> history, String userMessage) {
        List<Object> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT));
        for (Turn t : history) {
            messages.add(Map.of("role", t.fromUser() ? "user" : "assistant", "content", t.text()));
        }
        messages.add(Map.of("role", "user", "content", userMessage));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("max_tokens", 400);
        body.put("temperature", 0.4);
        return HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)))
                .build();
    }

    @SuppressWarnings("unchecked")
    private static String parseOpenAi(String json) {
        Map<String, Object> root = Json.read(json, Map.class);
        List<Object> choices = (List<Object>) root.get("choices");
        if (choices == null || choices.isEmpty()) {
            return null;
        }
        Map<String, Object> message = (Map<String, Object>) ((Map<String, Object>) choices.get(0)).get("message");
        Object content = message == null ? null : message.get("content");
        return content == null ? null : content.toString();
    }

    private static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String abbreviate(String s) {
        return s == null ? "" : s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }
}
