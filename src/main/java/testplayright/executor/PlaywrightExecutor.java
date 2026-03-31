package testplayright.executor;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.WaitForSelectorState;
import testplayright.db.DatabaseConnector;
import testplayright.model.DBConfig;
import testplayright.model.DBConfig.DBAction;
import testplayright.model.DBValidationResult;
import testplayright.model.ParsedStep;
import testplayright.model.TestCaseRow;
import testplayright.parser.StepParser;

import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Executes test steps on a Playwright browser and validates expectations.
 */
public class PlaywrightExecutor {

    private static final Pattern LOCATOR_KEY_PATTERN =
            Pattern.compile("^(id|name|type|class|xpath|css)\\s*=\\s*\"(.+?)\"$", Pattern.CASE_INSENSITIVE);

    private final boolean headless;
    private final String screenshotDir;

    public PlaywrightExecutor(boolean headless, String screenshotDir) {
        this.headless = headless;
        this.screenshotDir = screenshotDir;
    }

    /**
     * Execute a single test case. Fills in actualKey, actualValue, and result.
     */
    public void execute(TestCaseRow testCase) {
        try (Playwright playwright = Playwright.create()) {
            Browser browser = playwright.chromium().launch(
                    new BrowserType.LaunchOptions().setHeadless(headless)
            );
            BrowserContext context = browser.newContext();
            Page page = context.newPage();

            System.out.println("\n========================================");
            System.out.println("[Executor] Test Case Row " + (testCase.getRowIndex() + 1));
            System.out.println("[Executor] URL: " + testCase.getWebsite());
            System.out.println("========================================");

            // 0. Pre-clean: DELETE matching rows before INSERT tests (idempotency)
            if (testCase.isDbPreClean() && testCase.getDbConfig() != null
                    && testCase.getDbCheck() != null) {
                DatabaseConnector.preClean(testCase.getDbConfig(), testCase.getDbCheck());
            }

            // 1. Navigate to website
            page.navigate(testCase.getWebsite());
            page.waitForLoadState();
            System.out.println("[Executor] Page loaded");

            // 2. Execute steps
            Locator currentLocator = null;
            List<String> steps = testCase.getSteps();

            for (int i = 0; i < steps.size(); i++) {
                String rawStep = steps.get(i);
                if (rawStep == null || rawStep.trim().isEmpty()) continue;

                ParsedStep parsed = StepParser.parse(rawStep);
                if (parsed == null) continue;

                System.out.println("[Step " + (i + 1) + "] " + parsed);

                switch (parsed.getType()) {
                    case LOCATOR:
                        currentLocator = resolveLocator(page, parsed.getLocatorStrategy(), parsed.getLocatorValue());
                        try {
                            currentLocator.waitFor(new Locator.WaitForOptions()
                                    .setState(WaitForSelectorState.VISIBLE)
                                    .setTimeout(10000));
                        } catch (Exception e) {
                            System.out.println("[Step " + (i + 1) + "] WARNING: Element not visible, continuing...");
                        }
                        break;

                    case INPUT:
                        if (currentLocator != null) {
                            currentLocator.fill(parsed.getInputText());
                            System.out.println("[Step " + (i + 1) + "] Typed: \"" + parsed.getInputText() + "\"");
                        } else {
                            System.out.println("[Step " + (i + 1) + "] WARNING: No locator set, skipping input");
                        }
                        break;

                    case ACTION:
                        // For INSERT: snapshot MAX(id) BEFORE the click/submit action
                        if (isSubmitAction(parsed) && testCase.getDbConfig() != null
                                && testCase.getDbConfig().getDbAction() == DBAction.INSERT
                                && testCase.getSnapshotId() < 0) {
                            long snap = DatabaseConnector.snapshotMaxId(testCase.getDbConfig());
                            testCase.setSnapshotId(snap);
                        }
                        executeAction(page, currentLocator, parsed, i + 1);
                        break;
                }
            }

            // 3. Wait for page to settle after actions (network idle, up to 10s)
            try {
                page.waitForLoadState(com.microsoft.playwright.options.LoadState.NETWORKIDLE,
                        new Page.WaitForLoadStateOptions().setTimeout(10000));
            } catch (Exception ignored) { /* timeout is fine, page may still be valid */ }

            // 4. Validate UI expectations
            validateExpectation(page, testCase);

            // 5. Screenshot on UI FAIL
            if ("FAIL".equals(testCase.getResult())) {
                takeScreenshot(page, testCase.getRowIndex());
            }

            System.out.println("[Executor] Result: " + testCase.getResult());
            System.out.println("[Executor] Expected: " + testCase.getExpectKey() + " = " + testCase.getExpectValue());
            System.out.println("[Executor] Actual:   " + testCase.getActualKey() + " = " + testCase.getActualValue());

            browser.close();

            // 6. DB Validation (after browser closes to release resources)
            if (testCase.getDbConfig() != null && testCase.getDbCheck() != null) {
                DBValidationResult dbResult = DatabaseConnector.validate(
                        testCase.getDbConfig(),
                        testCase.getDbCheck(),
                        testCase.getSnapshotId());
                testCase.setDbResult(dbResult.getDbResult());
                System.out.println("[Executor] DBResult: " + testCase.getDbResult());
            } else {
                testCase.setDbResult("SKIP");
            }
        } catch (Exception e) {
            System.err.println("[Executor] ERROR: " + e.getMessage());
            testCase.setActualKey(testCase.getExpectKey());
            testCase.setActualValue("ERROR: " + e.getMessage());
            testCase.setResult("FAIL");
        }
    }

    /**
     * Resolve a Playwright Locator from strategy and value.
     */
    private Locator resolveLocator(Page page, String strategy, String value) {
        switch (strategy.toLowerCase()) {
            case "id":    return page.locator("#" + value);
            case "name":  return page.locator("[name=\"" + value + "\"]");
            case "type":  return page.locator("[type=\"" + value + "\"]");
            case "class": return page.locator("." + value);
            case "xpath": return page.locator("xpath=" + value);
            case "css":   return page.locator(value);
            default:
                System.out.println("[Executor] Unknown strategy: " + strategy + ", using CSS");
                return page.locator(value);
        }
    }

    /**
     * Returns true if this action step is a form submission trigger (click, submit, press Enter).
     * Used to determine WHEN to take the MAX(id) snapshot for INSERT DB tests.
     */
    private boolean isSubmitAction(ParsedStep step) {
        if (step.getType() != ParsedStep.StepType.ACTION) return false;
        String a = step.getAction().toLowerCase();
        return a.equals("click") || a.equals("submit") || a.equals("pressenter") || a.equals("press");
    }

    /**
     * Execute an action step.
     */
    private void executeAction(Page page, Locator locator, ParsedStep step, int stepNum) {
        String action = step.getAction();

        switch (action) {
            case "click":
                if (locator != null) {
                    locator.click();
                    System.out.println("[Step " + stepNum + "] Clicked");
                }
                break;

            case "doubleclick":
                if (locator != null) {
                    locator.dblclick();
                    System.out.println("[Step " + stepNum + "] Double-clicked");
                }
                break;

            case "submit":
                if (locator != null) {
                    locator.click(); // Playwright doesn't have submit(), click suffices
                    System.out.println("[Step " + stepNum + "] Submitted (click)");
                }
                break;

            case "clear":
                if (locator != null) {
                    locator.clear();
                    System.out.println("[Step " + stepNum + "] Cleared");
                }
                break;

            case "hover":
                if (locator != null) {
                    locator.hover();
                    System.out.println("[Step " + stepNum + "] Hovered");
                }
                break;

            case "wait":
                try {
                    long ms = Long.parseLong(step.getActionParam());
                    Thread.sleep(ms);
                    System.out.println("[Step " + stepNum + "] Waited " + ms + "ms");
                } catch (Exception e) {
                    System.out.println("[Step " + stepNum + "] Invalid wait: " + step.getActionParam());
                }
                break;

            case "select":
                if (locator != null && step.getActionParam() != null) {
                    locator.selectOption(step.getActionParam());
                    System.out.println("[Step " + stepNum + "] Selected: " + step.getActionParam());
                }
                break;

            default:
                System.out.println("[Step " + stepNum + "] Unknown action: " + action);
        }
    }

    /**
     * Validate ExpectKey/ExpectValue against actual page state.
     */
    private void validateExpectation(Page page, TestCaseRow tc) {
        String expectKey = tc.getExpectKey();
        String expectValue = tc.getExpectValue();

        if (expectKey == null || expectKey.isEmpty()) {
            tc.setActualKey("");
            tc.setActualValue("");
            tc.setResult("PASS"); // no expectation = pass
            return;
        }

        // Remove surrounding quotes from expectValue if present
        expectValue = stripQuotes(expectValue);
        tc.setActualKey(expectKey);

        String actualValue = "";

        switch (expectKey.toLowerCase()) {
            case "url":
                // Wait for the expected URL (handles redirects after login, etc.)
                actualValue = waitForUrl(page, expectValue);
                break;

            case "message":
                // Wait up to 10s for the message/toast to appear in the DOM
                actualValue = waitForText(page, expectValue, 10000);
                break;

            case "title":
                actualValue = page.title();
                break;

            default:
                // Try as element locator: id="x", name="x", etc.
                Matcher m = LOCATOR_KEY_PATTERN.matcher(expectKey);
                if (m.matches()) {
                    String strategy = m.group(1);
                    String locValue = m.group(2);
                    Locator loc = resolveLocator(page, strategy, locValue);
                    try {
                        loc.waitFor(new Locator.WaitForOptions()
                                .setState(WaitForSelectorState.VISIBLE)
                                .setTimeout(5000));
                        // Try input value first, then text content
                        actualValue = loc.inputValue();
                        if (actualValue == null || actualValue.isEmpty()) {
                            actualValue = loc.textContent();
                        }
                    } catch (Exception e) {
                        actualValue = "ELEMENT_NOT_FOUND";
                    }
                } else {
                    // Try as plain text search (wait up to 5s)
                    actualValue = waitForText(page, expectValue, 5000);
                }
                break;
        }

        if (actualValue == null) actualValue = "";
        actualValue = actualValue.trim();

        tc.setActualValue(actualValue);

        // Compare
        if (expectValue.equals(actualValue)) {
            tc.setResult("PASS");
        } else {
            tc.setResult("FAIL");
        }
    }

    /**
     * Wait for the expected URL to appear (handles redirects).
     * Tries waitForURL first; on timeout returns the current URL.
     */
    private String waitForUrl(Page page, String expectedUrl) {
        try {
            page.waitForURL(expectedUrl,
                    new Page.WaitForURLOptions().setTimeout(15000));
            System.out.println("[Executor] URL matched: " + page.url());
        } catch (Exception e) {
            System.out.println("[Executor] waitForURL timeout, current URL: " + page.url());
        }
        return page.url();
    }

    /**
     * Wait for text to appear anywhere in the page (for toasts, alerts, messages).
     * Returns the matched text, or empty string if not found within timeout.
     */
    private String waitForText(Page page, String expectedText, int timeoutMs) {
        try {
            // Wait for an element containing the exact text to appear
            Locator textLocator = page.getByText(expectedText, new Page.GetByTextOptions().setExact(true));
            textLocator.waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.VISIBLE)
                    .setTimeout(timeoutMs));
            String found = textLocator.first().textContent();
            if (found != null) return found.trim();
        } catch (Exception e) {
            System.out.println("[Executor] waitForText (exact) timeout for: " + expectedText);
        }

        try {
            // Fallback: partial text match — check body
            String body = page.locator("body").textContent();
            if (body != null && body.contains(expectedText)) {
                return expectedText;
            }
        } catch (Exception ignored) {}

        return "";
    }

    /**
     * Take a screenshot on failure.
     */
    private void takeScreenshot(Page page, int rowIndex) {
        try {
            String timestamp = new SimpleDateFormat("HHmmss").format(new Date());
            String path = screenshotDir + "/fail_row" + (rowIndex + 1) + "_" + timestamp + ".png";
            page.screenshot(new Page.ScreenshotOptions()
                    .setPath(Paths.get(path))
                    .setFullPage(true));
            System.out.println("[Executor] Screenshot saved: " + path);
        } catch (Exception e) {
            System.err.println("[Executor] Screenshot failed: " + e.getMessage());
        }
    }

    /**
     * Remove surrounding quotes from a string.
     */
    private String stripQuotes(String s) {
        if (s != null && s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
}
