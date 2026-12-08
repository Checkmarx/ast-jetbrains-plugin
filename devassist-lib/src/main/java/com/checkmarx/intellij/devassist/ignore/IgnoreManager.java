package com.checkmarx.intellij.devassist.ignore;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.DevAssistSeverityThreshold;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Constants;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.common.ScanResult;
import com.checkmarx.intellij.devassist.inspection.DevAssistInspectionMgr;
import com.checkmarx.intellij.devassist.inspection.DevAssistScanScheduler;
import com.checkmarx.intellij.devassist.model.ScanIssue;
import com.checkmarx.intellij.devassist.model.Vulnerability;
import com.checkmarx.intellij.devassist.problems.ProblemHelper;
import com.checkmarx.intellij.devassist.problems.ProblemHolderService;
import com.checkmarx.intellij.devassist.telemetry.TelemetryService;
import com.checkmarx.intellij.devassist.utils.DevAssistConstants;
import com.checkmarx.intellij.devassist.utils.DevAssistUtils;
import com.checkmarx.intellij.devassist.utils.ScanEngine;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;

import java.nio.file.Paths;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static com.checkmarx.intellij.devassist.utils.DevAssistConstants.QUICK_FIX;
import static java.lang.String.format;

/**
 * Manages the ignore file (.checkmarxIgnored) within the project's workspace.
 * Handles reading, writing, and updating ignore entries.
 * Monitors the ignore file for changes and updates internal state accordingly.
 * Provides methods to ignore issues and update temporary ignore lists.
 */
public final class IgnoreManager {
    private static final Logger LOGGER = Utils.getLogger(IgnoreManager.class);
    private static IgnoreManager instance;
    private final Project project;
    private final ProblemHolderService problemHolder;
    private final IgnoreFileManager ignoreFileManager;

    public IgnoreManager(Project project) {
        this.project = project;
        this.problemHolder = ProblemHolderService.getInstance(project);
        this.ignoreFileManager = IgnoreFileManager.getInstance(project);
    }

    public static synchronized IgnoreManager getInstance(Project project) {
        if (instance == null || instance.project != project) {
            instance = new IgnoreManager(project);
        }
        return instance;
    }

    /**
     * Adds an entry to the ignore file.
     * After clicking on the ignore this vulnerability butten
     * Removes the corresponding scan issue from the problem holder.
     *
     * @param issueToIgnore The scan issue to ignore
     * @param clickId       The ID of the clicked action or vulnerability, used to retrieve additional details
     */
    public void addIgnoredEntry(ScanIssue issueToIgnore, String clickId) {
        LOGGER.debug(String.format("RTS-Ignore: Adding ignore entry for issue: %s", issueToIgnore.getTitle()));

        String vulnerabilityKey = createJsonKeyForIgnoreEntry(issueToIgnore, clickId);
        if (vulnerabilityKey.isEmpty()) {
            LOGGER.debug("RTS-Ignore: Ignoring vulnerability failed. Vulnerability key is empty.");
            return;
        }
        // Convert ScanIssue → IgnoreEntry
        IgnoreEntry ignoreEntry = buildIgnoreEntry(issueToIgnore, clickId);
        if (Objects.isNull(ignoreEntry)) {
            Utils.showNotification(Bundle.message(Resource.IGNORE_FAILED), "", NotificationType.ERROR, project, false, "");
            return;
        }
        LOGGER.debug(String.format("RTS-Ignore: Ignoring %s", vulnerabilityKey));
        ignoreFileManager.updateIgnoreData(vulnerabilityKey, ignoreEntry);
        TelemetryService.logIgnorePackageAction(issueToIgnore);
        scanFileAndUpdateResults(issueToIgnore.getFilePath(), issueToIgnore.getScanEngine());
        showIgnoreSuccessNotification(project, issueToIgnore, vulnerabilityKey);
        LOGGER.debug(String.format("RTS-Ignore: Successfully added ignore entry for issue: %s", issueToIgnore.getTitle()));
    }


    /**
     * Adds an entry to the ignore file for all occurrences of the specified issue.
     * This method performs the following steps:
     * 1. Creates a vulnerability key for the given issue
     * 2. Gets all issues from the problem holder and creates a deep copy
     * 3. Creates an ignore entry for the issue
     * 4. Iterates through all issues and adds matching ones to the ignore list
     * 5. Updates the ignore file and removes the issues from the problem holder
     *
     * @param issueToIgnore The scan issue to ignore across all files
     * @param clickId       The ID that was clicked to trigger the ignore action
     */
    public void addAllIgnoredEntry(ScanIssue issueToIgnore, String clickId) {
        LOGGER.debug(String.format("RTS-Ignore: Adding ignore entry for issue: %s", issueToIgnore.getTitle()));
        String vulnerabilityKey = createJsonKeyForIgnoreEntry(issueToIgnore, clickId);
        LOGGER.debug("RTS-Ignore: Ignoring all vulnerabilities for: " + vulnerabilityKey);
        Map<String, List<ScanIssue>> allIssues = new HashMap<>();
        for (Map.Entry<String, List<ScanIssue>> entry : problemHolder.getAllIssues().entrySet()) {
            allIssues.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        if (allIssues.isEmpty()) return;
        IgnoreEntry ignoreEntry = buildIgnoreEntry(issueToIgnore, clickId);
        if (Objects.isNull(ignoreEntry)) {
            Utils.showNotification(Bundle.message(Resource.IGNORE_FAILED), "", NotificationType.ERROR, project, false, "");
            return;
        }
        List<IgnoreEntry.FileReference> fileRefs = new ArrayList<>();
        for (List<ScanIssue> issues : allIssues.values()) {  // Safe: allIssues never mutates
            issues.removeIf(issue -> {
                if (!createJsonKeyForIgnoreEntry(issue, clickId).equals(vulnerabilityKey)) return false;
                // Mutate LIVE problemHolder (async-safe)
                fileRefs.add(new IgnoreEntry.FileReference(
                        ignoreFileManager.normalizePath(issue.getFilePath()),
                        true,
                        issue.getLocations().get(0).getLine(), ""));
                scanFileAndUpdateResults(issue.getFilePath(), issue.getScanEngine());
                return true;
            });
        }
        ignoreEntry.setFiles(fileRefs);
        ignoreFileManager.updateIgnoreData(vulnerabilityKey, ignoreEntry);
        TelemetryService.logIgnoreAllAction(issueToIgnore);
        LOGGER.debug(String.format("RTS-Ignore: Successfully added ignore entry for issue: %s", issueToIgnore.getTitle()));
        showIgnoreSuccessNotification(project, issueToIgnore, vulnerabilityKey);
    }


    /**
     * Revives a single ignored vulnerability.
     * Shows a notification with an "Undo" option that allows the user to restore the ignored state.
     * The revive operation is performed first, then the user can undo it if desired.
     * This follows the same pattern as the VS Code extension's revivePackage method.
     *
     * @param entryToRevive The ignore entry to revive
     */
    public void reviveSingleEntry(IgnoreEntry entryToRevive) {
        LOGGER.debug(format("RTS-Ignore: Reviving entry: %s", entryToRevive.getPackageName()));
        Map<String, IgnoreEntry> ignoredEntries = new HashMap<>(ignoreFileManager.getIgnoreData());

        // Count active files before reviving
        int fileCount = (int) entryToRevive.getFiles().stream()
                .filter(IgnoreEntry.FileReference::isActive)
                .count();
        // Perform the revive operation (sets all file references to inactive)
        boolean success = ignoreFileManager.reviveEntry(entryToRevive);
        if (!success) {
            Utils.showNotification(Bundle.message(Resource.REVIVE_FAILED), entryToRevive.getPackageName(), NotificationType.ERROR, project, false, "");
            LOGGER.warn(format("RTS-Ignore: Failed to revive entry: %s", entryToRevive.getPackageName()));
            return;
        }
        // Trigger rescan for affected files
        triggerRescanForEntry(entryToRevive);
        // Show notification with undo option
        showReviveUndoNotification(entryToRevive, fileCount, ignoredEntries);
        LOGGER.debug(format("RTS-Ignore: Successfully revived entry: %s", entryToRevive.getPackageName()));
    }

    /**
     * Revives multiple ignored vulnerabilities in bulk.
     * Shows a summary notification to the user and triggers rescans for all affected files.
     *
     * @param entriesToRevive List of package keys to revive
     */
    public void reviveMultipleEntries(List<IgnoreEntry> entriesToRevive) {
        if (entriesToRevive == null || entriesToRevive.isEmpty()) {
            LOGGER.warn("RTS-Ignore: No package keys provided for bulk revive");
            return;
        }
        int successCount = 0;
        int totalFileCount = 0;
        List<IgnoreEntry> failedIgnoreEntry = new ArrayList<>();

        for (IgnoreEntry entryToRevive : entriesToRevive) {
            int fileCount = (int) entryToRevive.getFiles().stream()
                    .filter(IgnoreEntry.FileReference::isActive)
                    .count();
            boolean success = ignoreFileManager.reviveEntry(entryToRevive);
            if (success) {
                successCount++;
                totalFileCount += fileCount;
                // Trigger rescan for affected files
                triggerRescanForEntry(entryToRevive);
                LOGGER.debug(String.format("RTS-Ignore: Successfully revived entry: %s", entryToRevive.getTitle()));
            } else {
                failedIgnoreEntry.add(entryToRevive);
                LOGGER.warn(String.format("RTS-Ignore: Failed to revive entry: %s", entryToRevive.getTitle()));
            }
        }
        // Show summary notification
        if (successCount > 0) {
            String message;
            if (successCount == 1) {
                message = String.format("Revived 1 vulnerability in %d file%s",
                        totalFileCount, totalFileCount == 1 ? "" : "s");
            } else {
                message = String.format("Revived %d vulnerabilities in %d file%s",
                        successCount, totalFileCount, totalFileCount == 1 ? "" : "s");
            }
            if (!failedIgnoreEntry.isEmpty()) {
                message += String.format(" (%d failed)", failedIgnoreEntry.size());
            }
            Utils.showNotification(message, "", NotificationType.INFORMATION, project, false, "");
        } else {
            Utils.showNotification("Failed to revive entries", "", NotificationType.ERROR, project, false, "");
        }
    }

    /**
     * Triggers rescan for files affected by the revived entry.
     * Iterates through all file references and schedules a rescan for each revived file.
     *
     * @param entry The ignore entry containing file references to rescan
     */
    private void triggerRescanForEntry(IgnoreEntry entry) {
        for (IgnoreEntry.FileReference fileRef : entry.getFiles()) {
            String fullPath = Paths.get(Objects.requireNonNull(project.getBasePath()),
                    fileRef.getPath()).toString().replace("\\", "/");
            VirtualFile vFile = LocalFileSystem.getInstance().findFileByPath(fullPath);
            if (vFile != null) {
                // Trigger rescan based on scanner type
                scanFileAndUpdateResults(fullPath, entry.getType());
            } else {
                LOGGER.warn(String.format("RTS-Ignore: Could not find file for rescan: %s", fullPath));
            }
        }
    }

    /**
     * Retrieves all ignore entries from the ignore file.
     *
     * @return list of ignore entries
     */
    public List<IgnoreEntry> getIgnoredEntries() {
        return ignoreFileManager.getAllIgnoreEntries();
    }

    public List<IgnoreEntry> getVisibleIgnoredEntries() {
        DevAssistSeverityThreshold threshold = DevAssistSeverityThreshold.fromValue(
                GlobalSettingsState.getInstance().getDevAssistSeverityThreshold());
        return getIgnoredEntries().stream()
                .filter(entry -> threshold.includes(entry.getSeverity()))
                .collect(Collectors.toList());
    }

    public String getIgnoreTempFilePath() {
        return ignoreFileManager.getTempListPath().toString();
    }

    /**
     * Scans the given file related to the specified scan issue and updates the analysis results.
     * This method schedules a scan for the provided file path, processes issues using a problem helper,
     * and ensures that inspections are triggered if a scan is not scheduled successfully.
     *
     * @param filePath   The path of the file to be scanned
     * @param scanEngine The scan engine to be used for scanning the file
     */
    public void scanFileAndUpdateResults(String filePath, ScanEngine scanEngine) {
        try {
            ApplicationManager.getApplication().invokeLater(() -> {
                PsiFile psiFile = DevAssistUtils.getPsiFileByFilePath(project, filePath);
                if (Objects.isNull(psiFile)) return;

                InspectionManager inspectionManager = InspectionManager.getInstance(project);
                if (Objects.isNull(inspectionManager)) return;

                Document document = PsiDocumentManager.getInstance(project).getDocument(psiFile);
                if (Objects.isNull(document)) return;

                ProblemHelper problemHelper = ProblemHelper.builder(psiFile, project)
                        .filePath(filePath)
                        .problemHolderService(problemHolder)
                        .isOnTheFly(true)
                        .manager(inspectionManager)
                        .document(document)
                        .build();

                boolean isScanScheduled = DevAssistScanScheduler.getInstance(project)
                        .scheduleScan(filePath, problemHelper, scanEngine);

                if (!isScanScheduled) {
                    LOGGER.debug("RTS-Ignore: Scan not scheduled, triggering inspection after ignoring vulnerability for file: {}.", filePath);
                    // trigger inspection if a scan is not scheduled
                    new DevAssistInspectionMgr().triggerInspection(project);
                }
            }, ModalityState.NON_MODAL);
        } catch (Exception e) {
            LOGGER.warn(format("RTS-Ignore: Exception occurred while trigger scan after ignoring vulnerability for file :%s ", filePath), e);
        }
    }

    /**
     * Converts a scan issue to an ignore entry.
     *
     * @param detail
     * @return
     */
    private IgnoreEntry buildIgnoreEntry(ScanIssue detail, String clickId) {
        switch (detail.getScanEngine()) {
            case IAC:
                return convertToIgnoredEntryIac(detail, clickId);
            case ASCA:
                return convertToIgnoredEntryAsca(detail, clickId);
            default:
                return convertToIgnoredEntry(detail, clickId);
        }
    }


    /**
     * Converts a ScanIssue to an IgnoreEntry for Infrastructure as Code (IaC) scan engine.
     * This method creates an IgnoreEntry with IaC-specific attributes including similarity ID,
     * package name, and file references. It handles validation of input parameters and logs warnings
     * if required data is missing.
     *
     * @param detail  The ScanIssue containing the IaC vulnerability details to be ignored
     * @param clickId The ID of the clicked action that triggered the ignore, used for vulnerability lookup.
     *                Can be either a quick fix ID or specific vulnerability ID
     * @return IgnoreEntry containing the converted IaC issue data, or null if required data is missing
     * or validation fails
     */
    public IgnoreEntry convertToIgnoredEntryIac(ScanIssue detail, String clickId) {
        if (Objects.isNull(clickId) || clickId.isEmpty()) {
            LOGGER.warn(format("RTS-Ignore: Ignore IAC issue failed. Action id is not found for IAC issue: %s.", detail.getTitle()));
            return null;
        }
        Vulnerability vulnerability = DevAssistUtils.getVulnerabilityDetails(detail,
                clickId.equals(QUICK_FIX) ? detail.getScanIssueId() : clickId);
        if (Objects.isNull(vulnerability)) {
            LOGGER.warn(format("RTS-Ignore: Ignore IAC issue failed. Vulnerability details not found for IAC issue: %s.", clickId));
            return null;
        }
        String relativePath = ignoreFileManager.normalizePath(detail.getFilePath());
        int line = detail.getLocations().get(0).getLine();
        IgnoreEntry entry = ignoreFileManager.getIgnoreData().computeIfAbsent(createJsonKeyForIgnoreEntry(detail, clickId), k -> {
            IgnoreEntry ignoreEntry = new IgnoreEntry();
            ignoreEntry.setType(detail.getScanEngine());
            ignoreEntry.setPackageName(vulnerability.getTitle());
            ignoreEntry.setSimilarityId(vulnerability.getSimilarityId());
            ignoreEntry.setSeverity(vulnerability.getSeverity());
            ignoreEntry.setDescription(vulnerability.getDescription());
            ignoreEntry.setFiles(List.of(new IgnoreEntry.FileReference(relativePath, true, line, "")));
            return ignoreEntry;
        });
        ifExistingIssue(detail, entry);
        entry.setDateAdded(Instant.now().toString());
        return entry;
    }

    /**
     * Converts a ScanIssue to an IgnoreEntry for ASCA scan engine.
     * This method creates an IgnoreEntry with ASCA-specific attributes including rule ID, severity,
     * package name, and file references. It handles validation of input parameters and logs warnings
     * if required data is missing.
     *
     * @param detail  The ScanIssue containing the ASCA vulnerability details to be ignored
     * @param clickId The ID of the clicked action or vulnerability, used to retrieve additional details
     * @return IgnoreEntry containing the converted ASCA issue data, or null if required data is missing
     */
    public IgnoreEntry convertToIgnoredEntryAsca(ScanIssue detail, String clickId) {

        if (Objects.isNull(clickId) || clickId.isEmpty()) {
            LOGGER.warn(format("RTS-Ignore: Ignore ASCA issue failed. Action id is not found for ASCA issue: %s.", detail.getTitle()));
            return null;
        }
        Vulnerability vulnerability = DevAssistUtils.getVulnerabilityDetails(detail,
                clickId.equals(QUICK_FIX) ? detail.getScanIssueId() : clickId);

        if (Objects.isNull(vulnerability)) {
            LOGGER.warn(format("RTS-Ignore: Ignore ASCA issue failed. Vulnerability details not found for ASCA issue: %s.", clickId));
            return null;
        }
        String relativePath = ignoreFileManager.normalizePath(detail.getFilePath());
        int line = detail.getLocations().get(0).getLine();
        IgnoreEntry entry = ignoreFileManager.getIgnoreData().computeIfAbsent(createJsonKeyForIgnoreEntry(detail, clickId), k -> {
            IgnoreEntry ignoreEntry = new IgnoreEntry();
            ignoreEntry.setType(detail.getScanEngine());
            ignoreEntry.setPackageName(vulnerability.getTitle());
            ignoreEntry.setRuleId(vulnerability.getRuleId());
            ignoreEntry.setSeverity(vulnerability.getSeverity());
            ignoreEntry.setDescription(vulnerability.getDescription());
            ignoreEntry.setFiles(List.of(new IgnoreEntry.FileReference(relativePath, true, line, vulnerability.getProblematicLine())));
            return ignoreEntry;
        });
        ifExistingIssue(detail, entry);
        entry.setDateAdded(Instant.now().toString());
        return entry;
    }

    /**
     * ScanIssue to IgnoreEntry conversion for remaining scanners (OSS, CONTAINERS, SECRETS)
     *
     * @param detail
     * @param clickId
     * @return
     */
    public IgnoreEntry convertToIgnoredEntry(ScanIssue detail, String clickId) {
        String relativePath = ignoreFileManager.normalizePath(detail.getFilePath());
        String vulnerabilityKey = createJsonKeyForIgnoreEntry(detail, clickId);
        int line = detail.getLocations().get(0).getLine();
        IgnoreEntry entry = ignoreFileManager.getIgnoreData().computeIfAbsent(vulnerabilityKey, k -> {
            IgnoreEntry.FileReference fileRef = new IgnoreEntry.FileReference(relativePath, true, line, "");
            ArrayList<IgnoreEntry.FileReference> fileReference = new ArrayList<>();
            fileReference.add(fileRef);
            IgnoreEntry ignoreEntry = new IgnoreEntry();
            ignoreEntry.setType(detail.getScanEngine());
            ignoreEntry.setPackageManager(detail.getPackageManager());
            if (detail.getScanEngine() == ScanEngine.CONTAINERS) {
                ignoreEntry.setPackageName(detail.getTitle() + ":" + detail.getImageTag());
                ignoreEntry.setImageName(detail.getTitle());
                ignoreEntry.setImageTag(detail.getImageTag());
            } else {
                ignoreEntry.setPackageName(detail.getTitle());
            }
            ignoreEntry.setPackageVersion(detail.getPackageVersion());
            ignoreEntry.setSimilarityId(detail.getSimilarityId());
            ignoreEntry.setRuleId(detail.getRuleId());
            ignoreEntry.setFiles(fileReference);
            ignoreEntry.setSecretValue(detail.getSecretValue());

            return ignoreEntry;
        });
        ifExistingIssue(detail, entry);
        Optional.ofNullable(detail.getSeverity()).ifPresent(entry::setSeverity);
        Optional.ofNullable(detail.getDescription()).ifPresent(entry::setDescription);
        entry.setDateAdded(Instant.now().toString());

        return entry;
    }

    /**
     * Updates or adds file reference for an existing issue in the ignore entry.
     * If a file reference with matching path and line already exists, sets it to active.
     * Otherwise, adds a new file reference to the ignore entry.
     *
     * @param detail The scan issue containing file path and line information
     * @param entry  The ignore entry to update with file references
     */
    private void ifExistingIssue(ScanIssue detail, IgnoreEntry entry) {
        String relativePath = ignoreFileManager.normalizePath(detail.getFilePath());
        int line = detail.getLocations().get(0).getLine();
        String problematicLine = null;
        if (detail.getScanEngine() == ScanEngine.ASCA && detail.getVulnerabilities() != null && !detail.getVulnerabilities().isEmpty()) {
            // Find the matching vulnerability for this line
            for (Vulnerability v : detail.getVulnerabilities()) {
                // You may want to match by line or other criteria if needed
                problematicLine = v.getProblematicLine();
                break; // Use the first for now, or improve as needed
            }
        }
        // Ensure files list is mutable
        if (!(entry.getFiles() instanceof ArrayList)) {
            entry.setFiles(new ArrayList<>(entry.getFiles()));
        }
        Optional<IgnoreEntry.FileReference> existing = entry.getFiles().stream()
                .filter(fileReference -> fileReference.getPath().equals(relativePath) && fileReference.getLine() == line)
                .findFirst();
        if (existing.isPresent()) {
            existing.get().setActive(true);
            // Update problematicLine if ASCA and not set or different
            if (detail.getScanEngine() == ScanEngine.ASCA && problematicLine != null &&
                (existing.get().getProblematicLine() == null || !existing.get().getProblematicLine().equals(problematicLine))) {
                existing.get().setProblematicLine(problematicLine);
            }
        } else {
            entry.getFiles().add(new IgnoreEntry.FileReference(relativePath, true, line, problematicLine));
        }
    }

    /**
     * Creates a unique key for the given scan issue.
     *
     * @param detail
     * @return
     */
    private String createJsonKeyForIgnoreEntry(ScanIssue detail, String clickId) {
        String relativePath = ignoreFileManager.normalizePath(detail.getFilePath());
        Vulnerability vulnerability;
        switch (detail.getScanEngine()) {
            case OSS:
                return formatJsonKeyForIgnoreEntry(detail.getScanEngine(), detail.getPackageManager(), detail.getTitle(), detail.getPackageVersion());
            case CONTAINERS:
                // imageName:imageTag
                return formatJsonKeyForIgnoreEntry(detail.getScanEngine(), detail.getTitle(), detail.getImageTag(), "");
            case SECRETS:
                // title:secretValue:filePath
                return formatJsonKeyForIgnoreEntry(detail.getScanEngine(), detail.getTitle(), detail.getSecretValue(), relativePath);
            case IAC:
                vulnerability = DevAssistUtils.getVulnerabilityDetails(detail,
                        clickId.equals(QUICK_FIX) ? detail.getScanIssueId() : clickId);
                return Objects.nonNull(vulnerability) ?
                        formatJsonKeyForIgnoreEntry(detail.getScanEngine(), vulnerability.getTitle(), vulnerability.getSimilarityId(), relativePath) : "";
            case ASCA:
                vulnerability = DevAssistUtils.getVulnerabilityDetails(detail,
                        clickId.equals(QUICK_FIX) ? detail.getScanIssueId() : clickId);
                return Objects.nonNull(vulnerability) ?
                        formatJsonKeyForIgnoreEntry(detail.getScanEngine(), vulnerability.getTitle(), vulnerability.getRuleId().toString(), relativePath) : "";
            default:
                LOGGER.warn("Unknown scan engine: " + detail.getScanEngine() + ", using fallback key");
                return formatJsonKeyForIgnoreEntry(detail.getScanEngine(), "", "", detail.getTitle());
        }
    }

    private String formatJsonKeyForIgnoreEntry(ScanEngine scanEngine, String title, String packageName, String path) {
        if (scanEngine == ScanEngine.CONTAINERS) {
            return format("%s:%s", title, packageName);
        } else {
            return format("%s:%s:%s", title, packageName, path);
        }

    }

    private void showIgnoreSuccessNotification(Project project, ScanIssue detail, String vulnerabilityKey) {
        switch (detail.getScanEngine()) {
            case OSS:
                Utils.showNotification("Package", detail.getTitle() + "@" + detail.getPackageVersion() + " " + Bundle.message(Resource.IGNORE_SUCCESS), NotificationType.INFORMATION, project, false, "");
                break;
            case SECRETS:
                Utils.showNotification("Secret", detail.getTitle() + " " + Bundle.message(Resource.IGNORE_SUCCESS), NotificationType.INFORMATION, project, false, "");
                break;
            case ASCA:
                Utils.showNotification("ASCA rule", vulnerabilityKey.split(":", 2)[0] + " " + Bundle.message(Resource.IGNORE_SUCCESS), NotificationType.INFORMATION, project, false, "");
                break;
            case CONTAINERS:
                Utils.showNotification("Container", detail.getTitle() + "@" + detail.getImageTag() + " " + Bundle.message(Resource.IGNORE_SUCCESS), NotificationType.INFORMATION, project, false, "");
                break;
            case IAC:
                Utils.showNotification("IaC finding", vulnerabilityKey.split(":", 2)[0] + " " + Bundle.message(Resource.IGNORE_SUCCESS), NotificationType.INFORMATION, project, false, "");
                break;
            default:
                Utils.showNotification(Bundle.message(Resource.IGNORE_SUCCESS), "", NotificationType.INFORMATION, project, false, "");
                break;

        }
    }

    /**
     * Shows a notification when an entry is revived, with an undo option.
     * The notification includes:
     * - The package name that was revived
     * - Number of files affected
     * - An undo button that restores the ignored state
     * <p>
     * When undo is clicked, it:
     * 1. Restores all file references to active state
     * 2. Updates the ignore data
     * 3. Triggers a rescan of affected files
     * 4. Expires the notification
     *
     * @param entryToRevive  The ignore entry that was revived and may need to be restored
     * @param fileCount      Number of files affected by this revival
     * @param ignoredEntries Map of all currently ignored entries, used to restore state on undo
     */
    private void showReviveUndoNotification(IgnoreEntry entryToRevive, int fileCount, Map<String, IgnoreEntry> ignoredEntries) {
        String message = format("%s", entryToRevive.getPackageName());
        Notification notification = NotificationGroupManager.getInstance()
                .getNotificationGroup(Constants.NOTIFICATION_GROUP_ID)
                .createNotification(message, format("vulnerability has been revived in %d file%s", fileCount, fileCount == 1 ? "" : "s"), NotificationType.INFORMATION);
        // Add undo action that restores the ignored state
        notification.addAction(NotificationAction.createSimple(
                DevAssistConstants.UNDO,
                () -> {
                    LOGGER.debug(format("RTS-Ignore: Undoing revive for entry: %s", entryToRevive.getPackageName()));
                    // Restore all files to active (ignored) state
                    for (IgnoreEntry.FileReference file : entryToRevive.getFiles()) {
                        file.setActive(true);
                    }
                    for (Map.Entry<String, IgnoreEntry> mapEntry : ignoredEntries.entrySet()) {
                        if (mapEntry.getValue().equals(entryToRevive)) {  // Use content comparison
                            ignoreFileManager.updateIgnoreData(mapEntry.getKey(), entryToRevive);
                            triggerRescanForEntry(entryToRevive);
                            LOGGER.debug(format("RTS-Ignore: Successfully undone revive for entry: %s", entryToRevive.getPackageName()));
                            break;
                        }
                    }
                    // Expire the notification
                    notification.expire();
                }
        ));
        notification.notify(project);
    }

    /**
     * Updates line numbers for ignored entries based on new scan results.
     * This method processes scan results to update line numbers for ignored vulnerabilities when code changes cause line number shifts.
     * It performs the following steps:
     * 1. Extracts issues from scan results for the specified file
     * 2. Creates a lookup map of scan issues by their ignore entry keys
     * 3. Updates line numbers in ignore entries if they have changed
     * 4. Removes ignore entries that are no longer present in scan results
     * 5. Saves changes to disk if any updates were made
     *
     * @param fullScanResults The scan results containing updated line numbers and issues
     * @param filePath        The path of the file that was scanned and needs line number updates
     */
    public void updateLineNumbersForIgnoredEntries(ScanResult<?> fullScanResults, String filePath) {
        List<ScanIssue> allIssuesForFile = fullScanResults.getIssues();
        if (allIssuesForFile == null || allIssuesForFile.isEmpty()) {
            LOGGER.debug(String.format("RTS-Ignore: No issues found in scan results for file: %s", filePath));
            return;
        }
        ScanEngine scanEngineType = allIssuesForFile.get(0).getScanEngine();
        if (Objects.isNull(scanEngineType)) {
            LOGGER.debug(String.format("RTS-Ignore: Scan engine type is null for file: %s", filePath));
            return;
        }
        LOGGER.debug(String.format("RTS-Ignore: Updating line number for ignored entries called for engine: %s, file: %s", scanEngineType, filePath));
        boolean hasChanges = false;
        List<String> keysToRemove = new ArrayList<>();
        Map<String, ScanIssue> scanIssueKeyMap = new HashMap<>();
        for (ScanIssue scanIssue : allIssuesForFile) {
            List<String> keysForIssue = createIgnoreKeysForScanIssue(scanIssue);
            for (String key : keysForIssue) {
                scanIssueKeyMap.put(key, scanIssue);
            }
        }
        String relativePath = ignoreFileManager.normalizePath(filePath);
        // Iterate through all ignore entries
        for (Map.Entry<String, IgnoreEntry> mapEntry : ignoreFileManager.getIgnoreData().entrySet()) {
            IgnoreEntry ignoreEntry = mapEntry.getValue();
            if (ignoreEntry.getType() != scanEngineType) {
                LOGGER.debug(String.format("RTS-Ignore: Skipping entry %s (engine: %s) - current scan is for engine: %s", mapEntry.getKey(), ignoreEntry.getType(), scanEngineType));
                continue; // Skip entries from different scan engines
            }
            ScanIssue matchingScanIssue = scanIssueKeyMap.get(mapEntry.getKey());
            if (matchingScanIssue != null) {
                String matchingIssuePath = ignoreFileManager.normalizePath(matchingScanIssue.getFilePath());
                if (matchingIssuePath.equals(relativePath)) {
                    if (Objects.isNull(matchingScanIssue.getLocations()) || matchingScanIssue.getLocations().isEmpty())
                        continue;
                    // The matching scan issue is from the current file - update line number if needed
                    int newLineNumber = Optional.of(matchingScanIssue.getLocations().get(0).getLine()).orElse(0);
                    // Find the file reference for this file path
                    for (IgnoreEntry.FileReference fileRef : ignoreEntry.getFiles()) {
                        if (fileRef.getPath().equals(relativePath) && fileRef.isActive()) {
                            int oldLineNumber = fileRef.getLine();
                            if (oldLineNumber != newLineNumber) {
                                fileRef.setLine(newLineNumber);
                                hasChanges = true;
                            }
                        }
                    }
                }
            } else {
                // Not found in scan results - check if this entry has file references for the current file
                boolean hasFileRefForCurrentFile = ignoreEntry.getFiles().stream()
                        .anyMatch(fileRef -> fileRef.getPath().equals(relativePath) && fileRef.isActive());
                if (hasFileRefForCurrentFile) {
                    keysToRemove.add(mapEntry.getKey());
                    LOGGER.debug(String.format("RTS-Ignore: Entry %s (engine: %s) not found in %s scan results for file %s, marking for removal",
                            mapEntry.getKey(), ignoreEntry.getType(), scanEngineType, relativePath));
                }
            }
        }
        // IaC similarity IDs include line info and change when lines shift; rescue marked entries via secondary title match
        if (scanEngineType == ScanEngine.IAC) {
            hasChanges |= applyIacReKeying(allIssuesForFile, relativePath, keysToRemove);
        }
        updateInIgnoredEntries(keysToRemove, hasChanges, relativePath);
    }

    /**
     * Re-keys IaC ignore entries whose similarity IDs changed due to line number shifts.
     * IaC similarity IDs include line information and change when code lines move, causing a direct
     * key lookup to miss the entry. This method attempts a secondary match by vulnerability title
     * for each candidate entry and, when found, updates the map key, similarity ID, and line number
     * in-place. Entries that cannot be matched by title remain in {@code keysToRemove} for deletion.
     *
     * @param allIssuesForFile latest scan issues for the file (unfiltered, so ignored findings are present)
     * @param relativePath     normalized relative path of the file being processed
     * @param keysToRemove     keys already marked for removal; successfully re-keyed entries are removed from this list
     * @return {@code true} if at least one entry was re-keyed (i.e., ignore data was modified)
     */
    private boolean applyIacReKeying(List<ScanIssue> allIssuesForFile, String relativePath, List<String> keysToRemove) {
        boolean hasChanges = false;
        Map<String, IgnoreEntry> ignoreData = ignoreFileManager.getIgnoreData();
        List<String> rekeyedKeys = new ArrayList<>();
        for (String key : new ArrayList<>(keysToRemove)) {
            IgnoreEntry entry = ignoreData.get(key);
            if (entry == null || entry.getType() != ScanEngine.IAC) continue;
            int storedLine = entry.getFiles().stream()
                    .filter(f -> f.getPath().equals(relativePath) && f.isActive())
                    .mapToInt(IgnoreEntry.FileReference::getLine)
                    .findFirst().orElse(0);
            Vulnerability secondaryMatch = findIacVulnerabilityByTitle(allIssuesForFile, entry.getPackageName(), storedLine);
            if (secondaryMatch != null) {
                String newSimilarityId = secondaryMatch.getSimilarityId();
                String newKey = formatJsonKeyForIgnoreEntry(ScanEngine.IAC, entry.getPackageName(), newSimilarityId, relativePath);
                int newLine = findLineForIacVulnerability(allIssuesForFile, newSimilarityId);
                LOGGER.debug(String.format("RTS-Ignore: IaC entry similarity ID changed, re-keying: %s -> %s", key, newKey));
                ignoreData.remove(key);
                entry.setSimilarityId(newSimilarityId);
                for (IgnoreEntry.FileReference fileRef : entry.getFiles()) {
                    if (fileRef.getPath().equals(relativePath) && fileRef.isActive()) {
                        fileRef.setLine(newLine > 0 ? newLine : storedLine);
                    }
                }
                ignoreData.put(newKey, entry);
                rekeyedKeys.add(key);
                hasChanges = true;
            } else {
                LOGGER.debug(String.format("RTS-Ignore: IaC entry %s not found in scan results for file %s, marking for removal", key, relativePath));
            }
        }
        keysToRemove.removeAll(rekeyedKeys);
        return hasChanges;
    }

    /**
     * Finds an IaC vulnerability with the given title in the scan results,
     * preferring the one whose containing scan issue is at the closest line to {@code storedLine}.
     */
    private Vulnerability findIacVulnerabilityByTitle(List<ScanIssue> scanIssues, String title, int storedLine) {
        Vulnerability closest = null;
        int minDistance = Integer.MAX_VALUE;
        for (ScanIssue si : scanIssues) {
            if (si.getScanEngine() != ScanEngine.IAC || si.getVulnerabilities() == null) continue;
            int issueLine = (si.getLocations() == null || si.getLocations().isEmpty()) ? 0 : si.getLocations().get(0).getLine();
            int distance = Math.abs(issueLine - storedLine);
            for (Vulnerability v : si.getVulnerabilities()) {
                if (title.equals(v.getTitle()) && distance < minDistance) {
                    closest = v;
                    minDistance = distance;
                }
            }
        }
        return closest;
    }

    /**
     * Returns the line number of the scan issue that contains an IaC vulnerability with the given similarity ID.
     */
    private int findLineForIacVulnerability(List<ScanIssue> scanIssues, String similarityId) {
        for (ScanIssue si : scanIssues) {
            if (si.getScanEngine() != ScanEngine.IAC || si.getVulnerabilities() == null) continue;
            boolean hasMatch = si.getVulnerabilities().stream()
                    .anyMatch(v -> similarityId.equals(v.getSimilarityId()));
            if (hasMatch) {
                return (si.getLocations() == null || si.getLocations().isEmpty()) ? 0 : si.getLocations().get(0).getLine();
            }
        }
        return 0;
    }

    /**
     * Updates the ignored entries based on scan results and line number changes.
     * Removes entries that are no longer valid and saves updates to disk if needed.
     * This will update the data that we already modified in the map of ignored entries
     *
     * @param keysToRemove List of keys to remove from ignore data
     * @param toUpdate     Flag indicating whether line numbers were updated and need to be saved
     * @param relativePath Relative path of the file being processed
     */
    private void updateInIgnoredEntries(List<String> keysToRemove, boolean toUpdate, String relativePath) {
        if (!keysToRemove.isEmpty()) {
            for (String keyToRemove : keysToRemove) {
                ignoreFileManager.getIgnoreData().remove(keyToRemove);
                toUpdate = true;
            }
        }
        if (toUpdate) {
            ignoreFileManager.saveIgnoreDataToDisk();
            LOGGER.info(String.format("RTS-Ignore: Line numbers updated and saved for file: %s", relativePath));
        } else {
            LOGGER.debug(String.format("RTS-Ignore: No line number changes detected for file: %s", relativePath));
        }
    }

    /**
     * Checks if there are any ignored entries for the specified scan engine type.
     * This method searches through all ignore entries and determines if any match
     * the provided scan engine type.
     *
     * @param scanEngine The scan engine type to check for ignored entries
     * @return {@code true} if there are any ignored entries for the specified scan engine,
     * {@code false} otherwise
     */
    public boolean hasIgnoredEntries(ScanEngine scanEngine) {
        return ignoreFileManager.getIgnoreData().values().stream()
                .anyMatch(entry -> entry.getType() == scanEngine);
    }

    /**
     * Creates a list of ignore entry keys for a given scan issue.
     * For IAC and ASCA scan engines, it generates keys for each vulnerability found in the scan issue.
     * For other scan engines (OSS, SECRETS, CONTAINERS), it generates a single key using the quick fix ID.
     *
     * @param scanIssue The scan issue to create ignore keys for
     * @return A list of unique keys that can be used to identify ignore entries for this scan issue
     */
    private List<String> createIgnoreKeysForScanIssue(ScanIssue scanIssue) {
        List<String> keys = new ArrayList<>();
        // Default behavior (OSS, SECRETS, CONTAINERS)
        if (scanIssue.getScanEngine().equals(ScanEngine.IAC) || scanIssue.getScanEngine().equals(ScanEngine.ASCA)) {
            // IAC / ASCA – build key for EACH vulnerability
            if (scanIssue.getVulnerabilities() == null || scanIssue.getVulnerabilities().isEmpty()) {
                LOGGER.debug("RTS-Ignore: No vulnerabilities found for scan issue: {}", scanIssue.getTitle());
                return keys;
            }
            for (Vulnerability vulnerability : scanIssue.getVulnerabilities()) {
                String vulnerabilityId = vulnerability.getVulnerabilityId();
                if (vulnerabilityId == null || vulnerabilityId.isEmpty()) {
                    continue;
                }
                String key = createJsonKeyForIgnoreEntry(scanIssue, vulnerabilityId);
                if (!key.isEmpty()) {
                    keys.add(key);
                }
            }
        } else {
            String key = createJsonKeyForIgnoreEntry(scanIssue, QUICK_FIX);
            if (!key.isEmpty()) {
                keys.add(key);
            }
            return keys;
        }
        return keys;
    }

    /**
     * Updates line numbers for ignored ASCA entries based on new scan results, using problematicLine content for matching.
     * For each ignored file reference, if a scan result with the same problematicLine is found, update the line number in the ignore entry.
     * Removes file references and ignore entries that are no longer present in the scan result.
     *
     * This method accepts a ScanResult containing UNFILTERED scan results (all vulnerabilities, including already-ignored ones).
     * This ensures accurate tracking of all vulnerabilities for proper ignore entry management.
     *
     * @param fullScanResults The scan results containing updated line numbers and issues (must be UNFILTERED)
     * @param filePath        The path of the file that was scanned and needs line number updates
     */
    public void updateLineNumbersForIgnoredEntriesByProblematicLine(ScanResult<?> fullScanResults, String filePath) {
        List<ScanIssue> allIssuesForFile = fullScanResults.getIssues();
        if (allIssuesForFile == null || allIssuesForFile.isEmpty()) {
            LOGGER.debug(String.format("ASCA-Ignore: No issues found in scan results for file: %s", filePath));
            return;
        }
        String relativePath = ignoreFileManager.normalizePath(filePath);
        boolean hasChanges = false;
        // Build a list of all vulnerabilities with their problematicLine and line number
        List<VulnerabilityWithLine> vulnerabilitiesWithLine = new ArrayList<>();
        Set<String> presentProblematicLines = new HashSet<>();
        for (ScanIssue scanIssue : allIssuesForFile) {
            if (scanIssue.getVulnerabilities() != null) {
                for (Vulnerability v : scanIssue.getVulnerabilities()) {
                    int line = (scanIssue.getLocations() != null && !scanIssue.getLocations().isEmpty())
                            ? scanIssue.getLocations().get(0).getLine() : 0;
                    vulnerabilitiesWithLine.add(new VulnerabilityWithLine(v.getProblematicLine(), line));
                    if (v.getProblematicLine() != null) {
                        presentProblematicLines.add(v.getProblematicLine());
                    }
                }
            }
        }
        // Collect keys to remove
        List<String> keysToRemove = new ArrayList<>();
        // Iterate through all ignore entries using normal for-each
        for (Map.Entry<String, IgnoreEntry> mapEntry : ignoreFileManager.getIgnoreData().entrySet()) {
            IgnoreEntry ignoreEntry = mapEntry.getValue();
            if (!ScanEngine.ASCA.toString().equalsIgnoreCase(String.valueOf(ignoreEntry.getType()))) {
                continue; // Only process ASCA entries
            }
            // Remove file references that are not present in the scan result
            List<IgnoreEntry.FileReference> fileRefs = ignoreEntry.getFiles();
            List<IgnoreEntry.FileReference> fileRefsToRemove = new ArrayList<>();
            for (IgnoreEntry.FileReference fileRef : fileRefs) {
                if (fileRef.getPath().equals(relativePath) && fileRef.isActive()) {
                    String ignoredProblematicLine = fileRef.getProblematicLine();
                    // Find a matching vulnerability by problematicLine (null-safe)
                    VulnerabilityWithLine match = vulnerabilitiesWithLine.stream()
                            .filter(vwl -> Objects.equals(vwl.problematicLine, ignoredProblematicLine))
                            .findFirst().orElse(null);
                    if (match != null && match.line > 0 && fileRef.getLine() != match.line) {
                        fileRef.setLine(match.line);
                        hasChanges = true;
                    }
                    // If problematicLine is not present in the scan result, mark this file reference for removal
                    if (ignoredProblematicLine == null || !presentProblematicLines.contains(ignoredProblematicLine)) {
                        fileRefsToRemove.add(fileRef);
                        hasChanges = true;
                    }
                }
            }
            // Remove marked file references
            if (!fileRefsToRemove.isEmpty()) {
                fileRefs.removeAll(fileRefsToRemove);
            }
            // If no file references left, mark the key for removal
            if (ignoreEntry.getFiles().isEmpty()) {
                keysToRemove.add(mapEntry.getKey());
            }
        }
        // Remove keys from ignore data
        for (String keyToRemove : keysToRemove) {
            ignoreFileManager.getIgnoreData().remove(keyToRemove);
            hasChanges = true;
        }
        if (hasChanges) {
            ignoreFileManager.saveIgnoreDataToDisk();
            LOGGER.info(String.format("ASCA-Ignore: Line numbers and obsolete entries updated by problematicLine and saved for file: %s", relativePath));
        } else {
            LOGGER.debug(String.format("ASCA-Ignore: No line number or entry changes detected by problematicLine for file: %s", relativePath));
        }
    }

    // Helper class for matching problematicLine and line together
    private static class VulnerabilityWithLine {
        String problematicLine;
        int line;
        VulnerabilityWithLine(String problematicLine, int line) {
            this.problematicLine = problematicLine;
            this.line = line;
        }
    }

    /**
     * Removes all ASCA ignore entries and file references for a file when there are no issues in the scan result.
     *
     * @param filePath The path of the file for which ignore entries should be removed
     * @return true if any ignore entries were removed, false otherwise
     */
    public void removeIgnoreEntriesForFileIfEmpty(String filePath) {
        String relativePath = ignoreFileManager.normalizePath(filePath);
        List<String> keysToRemove = new ArrayList<>();
        boolean removed = false;
        for (Map.Entry<String, IgnoreEntry> mapEntry : ignoreFileManager.getIgnoreData().entrySet()) {
            IgnoreEntry ignoreEntry = mapEntry.getValue();
            if (!ScanEngine.ASCA.toString().equalsIgnoreCase(String.valueOf(ignoreEntry.getType()))) {
                continue;
            }
            // Remove file references for this file
            List<IgnoreEntry.FileReference> fileRefs = ignoreEntry.getFiles();
            fileRefs.removeIf(fileRef -> fileRef.getPath().equals(relativePath));
            // If no file references left, mark the key for removal
            if (ignoreEntry.getFiles().isEmpty()) {
                keysToRemove.add(mapEntry.getKey());
            }
        }
        // Remove keys from ignore data
        for (String keyToRemove : keysToRemove) {
            ignoreFileManager.getIgnoreData().remove(keyToRemove);
            removed = true;
        }
        if (removed) {
            ignoreFileManager.saveIgnoreDataToDisk();
            LOGGER.info(String.format("ASCA-Ignore: Removed ignore entries for file with no issues: %s", relativePath));
        }
    }

    /**
     * Checks if a specific ASCA vulnerability is ignored based on its problematicLine and rule name.
     * This is used to filter individual vulnerabilities within a ScanIssue that may contain
     * multiple vulnerabilities on the same line.
     * <p>
     * Matching uses both the problematicLine (code content) and the rule name (entry.packageName vs vulnerability.title)
     * because multiple different rules can flag the same line of code, producing the same problematicLine value.
     *
     * @param vulnerability  The specific vulnerability to check
     * @param ignoreEntries  The list of ignore entries to check against
     * @param filePath       The file path of the issue
     * @return {@code true} if this specific vulnerability is ignored; {@code false} otherwise
     */
    public boolean isAscaVulnerabilityIgnored(Vulnerability vulnerability, List<IgnoreEntry> ignoreEntries, String filePath) {
        String normalizedPath = ignoreFileManager.normalizePath(filePath);
        String issueProblematicLine = vulnerability.getProblematicLine();
        String vulnTitle = vulnerability.getTitle();
        for (IgnoreEntry entry : ignoreEntries) {
            if (entry.getType() != ScanEngine.ASCA) {
                continue;
            }
            // Match by rule name: the ignore entry's packageName must match the vulnerability's title (rule name)
            boolean ruleNameMatch = (entry.getPackageName() != null && entry.getPackageName().equals(vulnTitle))
                    || (entry.getPackageName() == null && vulnTitle == null);
            if (!ruleNameMatch) {
                continue;
            }
            for (IgnoreEntry.FileReference ref : entry.getFiles()) {
                boolean pathMatch = ref.isActive() && ref.getPath().equals(normalizedPath);
                boolean problematicLineMatch = (issueProblematicLine == null && ref.getProblematicLine() == null)
                        || (issueProblematicLine != null && issueProblematicLine.equals(ref.getProblematicLine()));
                if (pathMatch && problematicLineMatch) {
                    return true;
                }
            }
        }
        return false;
    }

}
