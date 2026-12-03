package com.checkmarx.intellij.devassist.ui.settings;

import com.checkmarx.intellij.common.resources.Resource;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/** The scanner section titles each plugin shows on the shared Assist settings page. */
public final class AssistPageTexts {

    private final Resource ascaTitle;
    private final Resource ossTitle;
    private final Resource secretsTitle;
    private final Resource containersTitle;
    private final Resource iacTitle;
    private final Resource iacScannerPrefix;

    private AssistPageTexts(Resource ascaTitle, Resource ossTitle, Resource secretsTitle, Resource containersTitle,
                            Resource iacTitle, Resource iacScannerPrefix) {
        this.ascaTitle = Objects.requireNonNull(ascaTitle);
        this.ossTitle = Objects.requireNonNull(ossTitle);
        this.secretsTitle = Objects.requireNonNull(secretsTitle);
        this.containersTitle = Objects.requireNonNull(containersTitle);
        this.iacTitle = Objects.requireNonNull(iacTitle);
        this.iacScannerPrefix = Objects.requireNonNull(iacScannerPrefix);
    }

    /**
     * @param iacScannerPrefix label of the container engine choice in the IaC section
     */
    public static @NotNull AssistPageTexts of(@NotNull Resource ascaTitle, @NotNull Resource ossTitle,
                                              @NotNull Resource secretsTitle, @NotNull Resource containersTitle,
                                              @NotNull Resource iacTitle, @NotNull Resource iacScannerPrefix) {
        return new AssistPageTexts(ascaTitle, ossTitle, secretsTitle, containersTitle, iacTitle, iacScannerPrefix);
    }

    public @NotNull Resource getAscaTitle() {
        return ascaTitle;
    }

    public @NotNull Resource getOssTitle() {
        return ossTitle;
    }

    public @NotNull Resource getSecretsTitle() {
        return secretsTitle;
    }

    public @NotNull Resource getContainersTitle() {
        return containersTitle;
    }

    public @NotNull Resource getIacTitle() {
        return iacTitle;
    }

    public @NotNull Resource getIacScannerPrefix() {
        return iacScannerPrefix;
    }
}
