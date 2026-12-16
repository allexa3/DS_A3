package ro.tuc.ds.ws.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Frame sent by the browser.
 * <ul>
 *   <li>{@code AUTH}: {@code token} - must be the first frame of every connection</li>
 *   <li>{@code CHAT}: {@code text}; an administrator also sets {@code to} (the client's user id)</li>
 *   <li>{@code PING}: keep-alive</li>
 * </ul>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Frame(String type, String token, String text, String to) {
}
