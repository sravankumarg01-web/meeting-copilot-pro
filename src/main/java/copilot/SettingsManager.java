package copilot;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.*;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Manages all application settings -- persisted to ~/.meeting-copilot/settings.json
 *
 * Categories: general, appearance, audio, ai, screen, privacy, shortcuts
 */
public class SettingsManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path settingsFile;
    private final Map<String, String> settings = new LinkedHashMap<>();

    // -- Default values -----------------------------------------------
    private static final Map<String, String> DEFAULTS = Map.ofEntries(
            // General
            Map.entry("general.alwaysOnTop", "true"),
            Map.entry("general.startMinimized", "false"),
            Map.entry("general.autoSaveSession", "true"),
            Map.entry("general.autoSaveIntervalSec", "60"),
            Map.entry("general.sessionTimeoutMin", "0"),

            // Appearance
            Map.entry("appearance.theme", "dark"),
            Map.entry("appearance.opacity", "0.85"),
            Map.entry("appearance.stealthOpacity", "0.3"),
            Map.entry("appearance.fontSize", "12"),
            Map.entry("appearance.windowWidth", "600"),
            Map.entry("appearance.windowHeight", "750"),
            Map.entry("appearance.compactWidth", "450"),
            Map.entry("appearance.compactHeight", "350"),

            // Audio
            Map.entry("audio.defaultSTT", "AssemblyAI (Cloud)"),
            Map.entry("audio.autoSelectMic", "true"),
            Map.entry("audio.silenceThreshold", "100"),

            // AI
            Map.entry("ai.defaultProvider", "FREELLM"),
            Map.entry("ai.defaultAnswerMode", "AUTO"),
            Map.entry("ai.codingTokenLimit", "4000"),
            Map.entry("ai.normalTokenLimit", "800"),
            Map.entry("ai.temperature", "0.3"),
            Map.entry("ai.questionCooldownSec", "15"),
            Map.entry("ai.maxConversationHistory", "10"),

            // Screen
            Map.entry("screen.maxCaptureWidth", "1280"),
            Map.entry("screen.captureDelaySec", "1.5"),
            Map.entry("screen.clipboardWatchEnabled", "true"),
            Map.entry("screen.fileWatchEnabled", "true"),
            Map.entry("screen.screenshotCooldownSec", "10"),

            // Privacy
            Map.entry("privacy.lockEnabled", "false"),
            Map.entry("privacy.lockPin", ""),
            Map.entry("privacy.clearOnExit", "false"),
            Map.entry("privacy.autoLockMin", "0"),

            // Shortcuts
            Map.entry("shortcuts.toggleStealth", "shift+meta+G"),
            Map.entry("shortcuts.toggleRecording", "shift+meta+S"),
            Map.entry("shortcuts.captureScreen", "shift+meta+X"),
            Map.entry("shortcuts.openAssistant", "shift+meta+SPACE"),
            Map.entry("shortcuts.toggleCompact", "shift+meta+M"),
            Map.entry("shortcuts.openChat", "shift+meta+C")
    );

    public SettingsManager() {
        settingsFile = Path.of(System.getProperty("user.home"), ".meeting-copilot", "settings.json");
        // Load defaults first, then override with saved values
        settings.putAll(DEFAULTS);
        load();
    }

    // -- Get / Set ----------------------------------------------------

    public String get(String key) {
        return settings.getOrDefault(key, DEFAULTS.getOrDefault(key, ""));
    }

    public int getInt(String key) {
        try { return Integer.parseInt(get(key)); } catch (NumberFormatException e) { return 0; }
    }

    public double getDouble(String key) {
        try { return Double.parseDouble(get(key)); } catch (NumberFormatException e) { return 0; }
    }

    public boolean getBool(String key) {
        return "true".equalsIgnoreCase(get(key));
    }

    public void set(String key, String value) {
        settings.put(key, value);
    }

    public void set(String key, int value) {
        settings.put(key, String.valueOf(value));
    }

    public void set(String key, double value) {
        settings.put(key, String.valueOf(value));
    }

    public void set(String key, boolean value) {
        settings.put(key, String.valueOf(value));
    }

    public Map<String, String> getAll() {
        return new LinkedHashMap<>(settings);
    }

    public String getDefault(String key) {
        return DEFAULTS.getOrDefault(key, "");
    }

    public void resetToDefaults() {
        settings.clear();
        settings.putAll(DEFAULTS);
        save();
    }

    // -- Persistence --------------------------------------------------

    public void load() {
        if (!Files.exists(settingsFile)) return;
        try {
            String json = Files.readString(settingsFile);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            for (var entry : obj.entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    settings.put(entry.getKey(), entry.getValue().getAsString());
                }
            }
        } catch (Exception e) {
            System.err.println("[Settings] Load failed: " + e.getMessage());
        }
    }

    public void save() {
        try {
            Files.createDirectories(settingsFile.getParent());
            // Only save non-default values to keep the file clean
            Map<String, String> toSave = new LinkedHashMap<>();
            for (var entry : settings.entrySet()) {
                String defaultVal = DEFAULTS.get(entry.getKey());
                if (defaultVal == null || !defaultVal.equals(entry.getValue())) {
                    toSave.put(entry.getKey(), entry.getValue());
                }
            }
            Files.writeString(settingsFile, GSON.toJson(toSave));
        } catch (IOException e) {
            System.err.println("[Settings] Save failed: " + e.getMessage());
        }
    }
}
