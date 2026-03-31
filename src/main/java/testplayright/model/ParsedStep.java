package testplayright.model;

/**
 * Represents a parsed step action
 */
public class ParsedStep {

    public enum StepType {
        LOCATOR,  // id="x", name="x", type="x", class="x", xpath="x", css="x"
        INPUT,    // text to type into previous locator
        ACTION    // click, submit, clear, hover, select, wait
    }

    private StepType type;
    private String locatorStrategy; // id, name, type, class, xpath, css
    private String locatorValue;    // the value inside quotes
    private String inputText;       // text to input
    private String action;          // click, submit, clear, hover
    private String actionParam;     // for wait=3000, select="value"

    // --- Constructors ---

    public static ParsedStep locator(String strategy, String value) {
        ParsedStep s = new ParsedStep();
        s.type = StepType.LOCATOR;
        s.locatorStrategy = strategy;
        s.locatorValue = value;
        return s;
    }

    public static ParsedStep input(String text) {
        ParsedStep s = new ParsedStep();
        s.type = StepType.INPUT;
        s.inputText = text;
        return s;
    }

    public static ParsedStep action(String action) {
        ParsedStep s = new ParsedStep();
        s.type = StepType.ACTION;
        s.action = action;
        return s;
    }

    public static ParsedStep actionWithParam(String action, String param) {
        ParsedStep s = new ParsedStep();
        s.type = StepType.ACTION;
        s.action = action;
        s.actionParam = param;
        return s;
    }

    // --- Getters ---

    public StepType getType() { return type; }
    public String getLocatorStrategy() { return locatorStrategy; }
    public String getLocatorValue() { return locatorValue; }
    public String getInputText() { return inputText; }
    public String getAction() { return action; }
    public String getActionParam() { return actionParam; }

    @Override
    public String toString() {
        switch (type) {
            case LOCATOR: return String.format("LOCATOR[%s=\"%s\"]", locatorStrategy, locatorValue);
            case INPUT:   return String.format("INPUT[\"%s\"]", inputText);
            case ACTION:  return actionParam != null
                    ? String.format("ACTION[%s=%s]", action, actionParam)
                    : String.format("ACTION[%s]", action);
            default:      return "UNKNOWN";
        }
    }
}
