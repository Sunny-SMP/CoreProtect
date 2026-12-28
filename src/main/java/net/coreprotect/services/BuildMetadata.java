package net.coreprotect.services;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import java.util.regex.Pattern;

public final class BuildMetadata {

    private static final String BUILD_PROPERTIES = "coreprotect-build.properties";
    private static final String PLUGIN_VERSION_KEY = "coreprotect.version";
    private static final String EDITION_BRANCH_KEY = "coreprotect.branch";
    private static final Pattern PLUGIN_VERSION_PATTERN = Pattern.compile("^\\d+(?:\\.\\d+)*(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?$");
    private static final BuildMetadata DEFAULT = fromClassLoader(BuildMetadata.class.getClassLoader());
    private static final Properties PROPERTIES = loadProperties(BuildMetadata.class.getClassLoader());

    private final String pluginVersion;
    private final String editionBranch;
    private final String validationError;

    private BuildMetadata(final String pluginVersion, final String editionBranch, final String validationError) {
        this.pluginVersion = pluginVersion;
        this.editionBranch = editionBranch;
        this.validationError = validationError;
    }

    public static String pluginVersion() {
        return DEFAULT.pluginVersion;
    }

    public static String editionBranch() {
        return DEFAULT.editionBranch;
    }

    /**
     * Short git commit the jar was built from, or "unknown" when unavailable.
     */
    public static String commit() {
        return value("coreprotect.commit");
    }

    /**
     * Git commit date of the build commit, or "unknown" when unavailable.
     */
    public static String commitTime() {
        return value("coreprotect.commit.time");
    }

    /**
     * True when the working tree had uncommitted changes at build time.
     */
    public static boolean dirty() {
        return Boolean.parseBoolean(value("coreprotect.dirty"));
    }

    /**
     * One-line summary for the startup log.
     */
    public static String summary() {
        final String version = pluginVersion().isEmpty() ? "unknown" : pluginVersion();
        final String branch = editionBranch().isEmpty() ? "none" : editionBranch().substring(1);
        return "Build: v" + version + ", branch " + branch + ", commit " + commit() + (dirty() ? "-dirty" : "")
                + ", committed " + commitTime();
    }

    /**
     * Commit and branch for the status command, such as "commit 1a2b3c4, sunny". Empty when the commit is unknown.
     */
    public static String commitLabel() {
        return commitLabel(commit(), dirty(), editionBranch());
    }

    static String commitLabel(final String commit, final boolean dirty, final String editionBranch) {
        if ("unknown".equals(commit)) {
            return "";
        }
        return "commit " + commit + (dirty ? "-dirty" : "") + (editionBranch.isEmpty() ? "" : ", " + editionBranch.substring(1));
    }

    private static String value(final String key) {
        final String value = trimToNull(PROPERTIES.getProperty(key));
        return value == null || isUnfilteredPlaceholder(value) ? "unknown" : value;
    }

    private static Properties loadProperties(final ClassLoader classLoader) {
        final Properties properties = new Properties();
        if (classLoader != null) {
            try (final InputStream stream = classLoader.getResourceAsStream(BUILD_PROPERTIES)) {
                if (stream != null) {
                    properties.load(stream);
                }
            } catch (final IOException | IllegalArgumentException e) {
                // Build info is informational only.
            }
        }
        return properties;
    }

    public static String validationError() {
        return DEFAULT.validationError;
    }

    public static boolean isValid() {
        return DEFAULT.validationError == null;
    }

    String getPluginVersion() {
        return this.pluginVersion;
    }

    String getEditionBranch() {
        return this.editionBranch;
    }

    String getValidationError() {
        return this.validationError;
    }

    boolean isMetadataValid() {
        return this.validationError == null;
    }

    static BuildMetadata fromClassLoader(final ClassLoader classLoader) {
        if (classLoader == null) {
            return new BuildMetadata("", "", "Missing build metadata resource: " + BUILD_PROPERTIES);
        }
        try (final InputStream stream = classLoader.getResourceAsStream(BUILD_PROPERTIES)) {
            return fromStream(stream);
        } catch (final IOException | IllegalArgumentException e) {
            return new BuildMetadata("", "", "Failed to load build metadata resource: " + BUILD_PROPERTIES);
        }
    }

    static BuildMetadata fromStream(final InputStream stream) {
        if (stream == null) {
            return new BuildMetadata("", "", "Missing build metadata resource: " + BUILD_PROPERTIES);
        }
        try {
            final Properties properties = new Properties();
            properties.load(stream);
            return fromProperties(properties);
        } catch (final IOException | IllegalArgumentException e) {
            return new BuildMetadata("", "", "Failed to load build metadata resource: " + BUILD_PROPERTIES);
        }
    }

    static BuildMetadata fromProperties(final Properties properties) {
        if (properties == null) {
            return new BuildMetadata("", "", "Missing build metadata properties");
        }
        final String rawBranch = trimToNull(properties.getProperty(EDITION_BRANCH_KEY));
        final String branch = normalizeBranch(rawBranch);

        final String version = trimToNull(properties.getProperty(PLUGIN_VERSION_KEY));
        if (version == null) {
            return new BuildMetadata("", branch, "Missing build metadata property: " + PLUGIN_VERSION_KEY);
        }
        if (isUnfilteredPlaceholder(version)) {
            return new BuildMetadata("", branch, "Unfiltered build metadata property: " + PLUGIN_VERSION_KEY);
        }
        if (!PLUGIN_VERSION_PATTERN.matcher(version).matches()) {
            return new BuildMetadata("", branch, "Invalid CoreProtect version format: " + version);
        }
        if (!hasPositiveNumericComponent(version)) {
            return new BuildMetadata("", branch, "CoreProtect version must be greater than 0: " + version);
        }
        return new BuildMetadata(version, branch, null);
    }

    private static String normalizeBranch(final String branch) {
        if (branch == null) {
            return "";
        }
        String trimmed = branch.trim();
        while (trimmed.startsWith("-")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty() || isUnfilteredPlaceholder(trimmed)) {
            return "";
        }
        return "-" + trimmed;
    }

    private static boolean isUnfilteredPlaceholder(final String value) {
        return value.startsWith("${") && value.endsWith("}");
    }

    private static String trimToNull(final String value) {
        if (value == null) {
            return null;
        }
        final String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean hasPositiveNumericComponent(final String version) {
        String numeric = version;
        final int dash = numeric.indexOf('-');
        final int plus = numeric.indexOf('+');
        int cut = -1;
        if (dash >= 0 && plus >= 0) {
            cut = Math.min(dash, plus);
        } else if (dash >= 0) {
            cut = dash;
        } else if (plus >= 0) {
            cut = plus;
        }
        if (cut >= 0) {
            numeric = numeric.substring(0, cut);
        }
        for (final String part : numeric.split("\\.")) {
            for (int i = 0; i < part.length(); i++) {
                if (part.charAt(i) != '0') {
                    return true;
                }
            }
        }
        return false;
    }
}
