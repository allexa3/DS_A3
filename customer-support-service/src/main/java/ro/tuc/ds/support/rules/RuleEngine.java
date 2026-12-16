package ro.tuc.ds.support.rules;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Rule based customer support: keyword / regular-expression matching over the normalised message (lower case, accents
 * removed, punctuation turned into spaces). Rules are tried in order, the first match wins, so the specific rules come
 * before the general ones. A message that matches no rule is handed to the AI assistant.
 */
@Component
public class RuleEngine {

    private final List<Rule> rules = List.of(
            Rule.of("human", "\\b(human|real person|operator|administrator|admin|agent|someone)\\b.*\\b(talk|speak|chat|contact|help|reach)\\b"
                    + "|\\b(talk|speak|chat|contact|reach)\\b.*\\b(human|real person|operator|administrator|admin|agent|someone)\\b",
                    "Your message has been forwarded to an administrator. They will answer in this chat as soon as they are available."),
            Rule.of("greeting", "^\\s*(hi|hello|hey|hiya|good (morning|afternoon|evening)|salut|buna)\\b",
                    "Hello! I'm the Energy Management support assistant. Ask me about your devices, your consumption charts or "
                            + "overconsumption alerts, or type \"help\" to see what I can answer."),
            Rule.of("thanks", "\\b(thanks|thank you|thx|multumesc|cheers|appreciate)\\b",
                    "You're welcome! Let me know if there is anything else I can help with."),
            Rule.of("goodbye", "\\b(bye|goodbye|see you|that is all|that s all|nothing else)\\b",
                    "Goodbye! The chat stays available whenever you need help."),
            Rule.of("password", "\\b(forgot|forget|reset|change|lost|recover)\\b.*\\bpassword\\b|\\bpassword\\b.*\\b(forgot|reset|lost|not working|wrong)\\b"
                    + "|\\b(can t|cannot|unable to|can not)\\b.*\\b(log ?in|sign ?in)\\b|\\bcan t log\\b",
                    "Passwords can only be reset by an administrator. Tell us your username and an administrator will set a new "
                            + "password for you. For your security, never send your password in this chat."),
            Rule.of("account", "\\b(change|update|edit|delete|remove|close)\\b.*\\b(email|e mail|username|name|profile|account)\\b",
                    "Account details are managed by the administrators. Write here what you would like to change and an "
                            + "administrator will take care of it."),
            Rule.of("add-device", "\\b(add|new|register|assign|attach|remove|connect)\\b.*\\b(device|meter|sensor)s?\\b",
                    "Devices are created and assigned to accounts by an administrator. Tell us which device you want to add or "
                            + "remove and an administrator will do it for you."),
            Rule.of("overconsumption", "\\b(overconsumption|over consumption|overconsume|alert|alerts|notification|notifications|warning|exceed|exceeded|too much)\\b",
                    "An overconsumption alert appears on screen when a device uses more energy in one hour than the maximum "
                            + "consumption configured for it. You get one alert per device and hour, and administrators receive the "
                            + "alerts of every device. Reduce the load of that device or ask an administrator to review its limit."),
            Rule.of("max-consumption", "\\b(maximum|max)\\b.*\\b(consumption|limit|value|kwh)\\b|\\b(threshold|limit)\\b",
                    "The maximum consumption of a device is the largest amount of energy (in kWh) it is expected to use in one "
                            + "hour. You can see it in the \"My devices\" list; if it looks wrong, ask an administrator to change it."),
            Rule.of("no-data", "\\b(no data|no measurements?|missing|empty|nothing (is )?(shown|showing|displayed)|not (showing|updating|updated)|zero|stuck|delay|delayed)\\b",
                    "Smart meters send one reading every 10 minutes and the hourly total grows with each reading, so the current "
                            + "hour is only complete when it ends. If a whole day is empty, the device may be offline or not assigned "
                            + "to you. Write here the device name and an administrator will check it."),
            Rule.of("chart", "\\b(chart|graph|plot|history|historical|hourly|yesterday|previous days?|calendar)\\b",
                    "Open \"My devices\", scroll to \"Energy consumption\", choose a device and pick a day from the calendar. The "
                            + "chart shows the energy used in every hour of that day, as a bar or a line chart."),
            Rule.of("frequency", "\\b(how often|frequency|every how|refresh|real time|realtime|live)\\b",
                    "Devices report their consumption every 10 minutes. Overconsumption alerts are pushed to you instantly while "
                            + "you are signed in, without refreshing the page."),
            Rule.of("kwh", "\\b(kwh|kilowatt|kilowatt hour|unit|units)\\b",
                    "kWh (kilowatt-hour) is the unit of energy: a 1 kW appliance running for one hour uses 1 kWh. The charts show "
                            + "the kWh consumed during each hour."),
            Rule.of("devices", "\\b(my|see|view|list|show|find|where)\\b.*\\b(devices?|meters?|sensors?)\\b|\\bdevices?\\b.*\\b(list|where|see)\\b",
                    "Your devices are listed on the \"My devices\" page right after you sign in, with their description and their "
                            + "maximum consumption. If a device is missing, ask an administrator to assign it to your account."),
            Rule.of("billing", "\\b(price|prices|tariff|bill|bills|invoice|cost|costs|payment|pay|cheaper)\\b",
                    "This application shows how much energy your devices consume; it does not handle tariffs, invoices or "
                            + "payments. Your energy supplier is responsible for billing."),
            Rule.of("logout", "\\b(log ?out|sign ?out|leave)\\b",
                    "Use the \"Sign out\" button in the top-right corner. Your session also ends automatically when it expires."),
            Rule.of("privacy", "\\b(privacy|private|secure|security|gdpr|safe|personal data)\\b",
                    "Every request is authenticated with a signed token, you can only see your own devices and consumption, and "
                            + "passwords are stored hashed. Chat messages are visible to you and to the administrators only."),
            Rule.of("hours", "\\b(opening|working|support) hours\\b|\\b(when|what time)\\b.*\\b(available|open|answer|reply)\\b|\\bavailable\\b",
                    "I'm available around the clock. Administrators answer in this chat during working hours; if you write "
                            + "outside them you will see their reply here the next time you open the chat."),
            Rule.of("help", "^\\s*(help|menu|options|what can you (do|answer)|commands|\\?)\\s*$|\\bwhat can you\\b|\\bhow does this work\\b",
                    "I can answer questions about: your devices, the consumption charts, overconsumption alerts, the maximum "
                            + "consumption of a device, how often data is updated, passwords and account changes, and signing out. "
                            + "Anything else is forwarded to an administrator.")
    );

    public int ruleCount() {
        return rules.size();
    }

    /** @return the predefined answer of the first rule that matches, or empty if no rule applies */
    public Optional<String> answer(String message) {
        return match(message).map(Rule::answer);
    }

    public Optional<Rule> match(String message) {
        if (message == null || message.isBlank()) {
            return Optional.empty();
        }
        String normalised = normalise(message);
        for (Rule rule : rules) {
            if (rule.matches(normalised)) {
                return Optional.of(rule);
            }
        }
        return Optional.empty();
    }

    static String normalise(String message) {
        String s = Normalizer.normalize(message, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        s = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9?]+", " ").trim();
        return s;
    }
}
