package com.checkmarx.intellij.common.settings;

import com.checkmarx.intellij.common.utils.Constants;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

@Getter
public enum DevAssistSeverityThreshold {

    CRITICAL(Constants.CRITICAL_SEVERITY),
    HIGH(Constants.HIGH_SEVERITY),
    MEDIUM(Constants.MEDIUM_SEVERITY),
    LOW(Constants.LOW_SEVERITY),
    INFO(Constants.INFO_SEVERITY);

    public static final DevAssistSeverityThreshold DEFAULT = HIGH;

    private final String label;

    DevAssistSeverityThreshold(String label) {
        this.label = label;
    }

    public String getCliValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    public List<String> getIncludedLabels() {
        return Arrays.stream(values())
                .filter(level -> level.ordinal() <= ordinal())
                .map(DevAssistSeverityThreshold::getLabel)
                .collect(Collectors.toList());
    }

    public boolean includes(@Nullable String severity) {
        if (severity == null || severity.isBlank()) {
            return true;
        }
        String trimmed = severity.trim();
        return Arrays.stream(values())
                .filter(level -> level.name().equalsIgnoreCase(trimmed))
                .findFirst()
                .map(level -> level.ordinal() <= ordinal())
                .orElse(true);
    }

    @NotNull
    public static DevAssistSeverityThreshold fromValue(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT;
        }
        String trimmed = value.trim();
        return Arrays.stream(values())
                .filter(level -> level.name().equalsIgnoreCase(trimmed))
                .findFirst()
                .orElse(DEFAULT);
    }

    @Override
    public String toString() {
        return label;
    }
}
