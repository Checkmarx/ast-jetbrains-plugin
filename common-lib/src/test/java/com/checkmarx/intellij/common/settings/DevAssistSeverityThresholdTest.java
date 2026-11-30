package com.checkmarx.intellij.common.settings;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DevAssistSeverityThresholdTest {

    @Test
    void defaultIsHigh() {
        assertEquals(DevAssistSeverityThreshold.HIGH, DevAssistSeverityThreshold.DEFAULT);
    }

    @Test
    void fromValue_matchesNamesIgnoringCaseAndSpaces() {
        assertEquals(DevAssistSeverityThreshold.CRITICAL, DevAssistSeverityThreshold.fromValue("CRITICAL"));
        assertEquals(DevAssistSeverityThreshold.HIGH, DevAssistSeverityThreshold.fromValue("high"));
        assertEquals(DevAssistSeverityThreshold.MEDIUM, DevAssistSeverityThreshold.fromValue(" Medium "));
        assertEquals(DevAssistSeverityThreshold.LOW, DevAssistSeverityThreshold.fromValue("Low"));
        assertEquals(DevAssistSeverityThreshold.INFO, DevAssistSeverityThreshold.fromValue("info"));
    }

    @Test
    void fromValue_missingOrUnknownValue_returnsHigh() {
        assertEquals(DevAssistSeverityThreshold.HIGH, DevAssistSeverityThreshold.fromValue(null));
        assertEquals(DevAssistSeverityThreshold.HIGH, DevAssistSeverityThreshold.fromValue(""));
        assertEquals(DevAssistSeverityThreshold.HIGH, DevAssistSeverityThreshold.fromValue("   "));
        assertEquals(DevAssistSeverityThreshold.HIGH, DevAssistSeverityThreshold.fromValue("critical,high"));
        assertEquals(DevAssistSeverityThreshold.HIGH, DevAssistSeverityThreshold.fromValue("Malicious"));
    }

    @Test
    void getCliValue_isLowercaseName() {
        assertEquals("critical", DevAssistSeverityThreshold.CRITICAL.getCliValue());
        assertEquals("high", DevAssistSeverityThreshold.HIGH.getCliValue());
        assertEquals("medium", DevAssistSeverityThreshold.MEDIUM.getCliValue());
        assertEquals("low", DevAssistSeverityThreshold.LOW.getCliValue());
        assertEquals("info", DevAssistSeverityThreshold.INFO.getCliValue());
    }

    @Test
    void getIncludedLabels_listsThisLevelAndAbove() {
        assertEquals(List.of("Critical"), DevAssistSeverityThreshold.CRITICAL.getIncludedLabels());
        assertEquals(List.of("Critical", "High"), DevAssistSeverityThreshold.HIGH.getIncludedLabels());
        assertEquals(List.of("Critical", "High", "Medium", "Low", "Info"), DevAssistSeverityThreshold.INFO.getIncludedLabels());
    }

    @Test
    void includes_levelsAtOrAboveThreshold() {
        assertTrue(DevAssistSeverityThreshold.HIGH.includes("Critical"));
        assertTrue(DevAssistSeverityThreshold.HIGH.includes("HIGH"));
        assertFalse(DevAssistSeverityThreshold.HIGH.includes("Medium"));
        assertFalse(DevAssistSeverityThreshold.HIGH.includes(" low "));
        assertFalse(DevAssistSeverityThreshold.CRITICAL.includes("High"));
        assertTrue(DevAssistSeverityThreshold.INFO.includes("Info"));
    }

    @Test
    void includes_maliciousMissingAndUnknownSeverities() {
        assertTrue(DevAssistSeverityThreshold.CRITICAL.includes("Malicious"));
        assertTrue(DevAssistSeverityThreshold.CRITICAL.includes(null));
        assertTrue(DevAssistSeverityThreshold.CRITICAL.includes(""));
        assertTrue(DevAssistSeverityThreshold.CRITICAL.includes("Unknown"));
        assertTrue(DevAssistSeverityThreshold.CRITICAL.includes("OK"));
    }

    @Test
    void toString_isDisplayLabel() {
        assertEquals("Medium", DevAssistSeverityThreshold.MEDIUM.toString());
    }
}
