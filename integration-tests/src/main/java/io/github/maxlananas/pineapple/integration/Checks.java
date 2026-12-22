package io.github.maxlananas.pineapple.integration;

import java.util.Objects;
import java.util.logging.Logger;

/**
 * Collects the results of a phase. The lines are read by the scripts next to this module.
 */
final class Checks {

    private final Logger logger;
    private final String phase;
    private int passed;
    private int failed;

    Checks(final Logger logger, final String phase) {
        this.logger = logger;
        this.phase = phase;
    }

    void equal(final String name, final Object expected, final Object actual) {
        this.that(name, Objects.equals(expected, actual), "expected " + expected + ", got " + actual);
    }

    void that(final String name, final boolean success, final String details) {
        if (success) {
            this.passed++;
            this.logger.info("PASS " + name + " (" + details + ")");
        } else {
            this.failed++;
            this.logger.severe("FAIL " + name + " (" + details + ")");
        }
    }

    void info(final String text) {
        this.logger.info("INFO " + text);
    }

    void done() {
        this.logger.info("DONE " + this.phase + " passed=" + this.passed + " failed=" + this.failed);
    }
}
