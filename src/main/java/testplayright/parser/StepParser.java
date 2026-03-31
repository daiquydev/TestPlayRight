package testplayright.parser;

import testplayright.model.ParsedStep;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses raw step strings from Excel into ParsedStep objects.
 *
 * Supported formats:
 *   LOCATOR:  id="value", name="value", type="value", class="value", xpath="value", css="value"
 *   INPUT:    "some text" (quoted string)
 *   ACTION:   click, submit, clear, hover, doubleclick
 *   ACTION+P: wait=3000, select="option_value"
 */
public class StepParser {

    // Matches: strategy="value"  e.g. id="user_name", name="password"
    private static final Pattern LOCATOR_PATTERN =
            Pattern.compile("^(id|name|type|class|xpath|css)\\s*=\\s*\"(.+?)\"$", Pattern.CASE_INSENSITIVE);

    // Matches: "some text" — quoted input text
    private static final Pattern INPUT_PATTERN =
            Pattern.compile("^\"(.*)\"$");

    // Matches: wait=3000, select="value"
    private static final Pattern ACTION_PARAM_PATTERN =
            Pattern.compile("^(wait|select)\\s*=\\s*\"?(.+?)\"?$", Pattern.CASE_INSENSITIVE);

    /**
     * Parse a single step string into a ParsedStep.
     * Returns null if the step is empty or unparseable.
     */
    public static ParsedStep parse(String rawStep) {
        if (rawStep == null || rawStep.trim().isEmpty()) {
            return null;
        }

        String step = rawStep.trim();

        // 1. Try LOCATOR: id="...", name="...", etc.
        Matcher locatorMatcher = LOCATOR_PATTERN.matcher(step);
        if (locatorMatcher.matches()) {
            String strategy = locatorMatcher.group(1).toLowerCase();
            String value = locatorMatcher.group(2);
            return ParsedStep.locator(strategy, value);
        }

        // 2. Try ACTION with param: wait=3000, select="value"
        Matcher actionParamMatcher = ACTION_PARAM_PATTERN.matcher(step);
        if (actionParamMatcher.matches()) {
            String action = actionParamMatcher.group(1).toLowerCase();
            String param = actionParamMatcher.group(2);
            return ParsedStep.actionWithParam(action, param);
        }

        // 3. Try simple ACTION: click, submit, clear, hover, doubleclick
        String lower = step.toLowerCase();
        if (lower.equals("click") || lower.equals("submit") || lower.equals("clear")
                || lower.equals("hover") || lower.equals("doubleclick")) {
            return ParsedStep.action(lower);
        }

        // 4. Try INPUT: "text" or any remaining text
        Matcher inputMatcher = INPUT_PATTERN.matcher(step);
        if (inputMatcher.matches()) {
            return ParsedStep.input(inputMatcher.group(1));
        }

        // 5. Fallback: treat as plain text input (unquoted)
        return ParsedStep.input(step);
    }
}
