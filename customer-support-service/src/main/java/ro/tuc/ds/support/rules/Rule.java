package ro.tuc.ds.support.rules;

import java.util.regex.Pattern;

/** A support rule: if the normalised message matches the pattern, the predefined answer is returned. */
public record Rule(String name, Pattern pattern, String answer) {

    static Rule of(String name, String regex, String answer) {
        return new Rule(name, Pattern.compile(regex), answer);
    }

    boolean matches(String normalisedMessage) {
        return pattern.matcher(normalisedMessage).find();
    }
}
