package copilot;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Tracks screenshot history with thumbnails and AI analysis results.
 * Stores screenshots in ~/.meeting-copilot/screenshots/
 */
public class ScreenshotHistory {

    private static final DateTimeFormatter FILE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final DateTimeFormatter DISPLAY_FMT = DateTimeFormatter.ofPattern("MMM dd HH:mm:ss");
    private static final int MAX_HISTORY = 50;

    private final Path screenshotDir;
    private final List<ScreenshotEntry> history = new ArrayList<>();

    public ScreenshotHistory() {
        screenshotDir = Path.of(System.getProperty("user.home"), ".meeting-copilot", "screenshots");
        try { Files.createDirectories(screenshotDir); } catch (IOException ignored) {}
        loadHistory();
    }

    /**
     * Save a screenshot and add to history.
     * @param base64Image the base64-encoded PNG image
     * @param source how it was captured (e.g., "Full Screen", "Region", "Clipboard")
     * @return the entry that was created
     */
    public ScreenshotEntry addScreenshot(String base64Image, String source) {
        try {
            String timestamp = LocalDateTime.now().format(FILE_FMT);
            String filename = "screenshot_" + timestamp + ".png";
            Path file = screenshotDir.resolve(filename);

            // Decode and save
            byte[] imageBytes = Base64.getDecoder().decode(base64Image);
            Files.write(file, imageBytes);

            ScreenshotEntry entry = new ScreenshotEntry();
            entry.filename = filename;
            entry.timestamp = System.currentTimeMillis();
            entry.source = source;
            entry.analysisResult = ""; // set later when AI responds

            history.add(0, entry); // newest first

            // Trim old entries
            while (history.size() > MAX_HISTORY) {
                ScreenshotEntry old = history.remove(history.size() - 1);
                try { Files.deleteIfExists(screenshotDir.resolve(old.filename)); } catch (IOException ignored) {}
            }

            return entry;
        } catch (Exception e) {
            System.err.println("[ScreenshotHistory] Save failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * Set the AI analysis result for a screenshot entry.
     */
    public void setAnalysisResult(ScreenshotEntry entry, String result) {
        if (entry != null) {
            entry.analysisResult = result;
        }
    }

    /**
     * Get all history entries (newest first).
     */
    public List<ScreenshotEntry> getHistory() {
        return Collections.unmodifiableList(history);
    }

    /**
     * Get the base64 image data for a screenshot.
     */
    public String getBase64(String filename) {
        try {
            Path file = screenshotDir.resolve(filename);
            byte[] bytes = Files.readAllBytes(file);
            return Base64.getEncoder().encodeToString(bytes);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Delete a specific screenshot.
     */
    public void delete(String filename) {
        history.removeIf(e -> e.filename.equals(filename));
        try { Files.deleteIfExists(screenshotDir.resolve(filename)); } catch (IOException ignored) {}
    }

    /**
     * Clear all screenshot history.
     */
    public void clearAll() {
        for (ScreenshotEntry entry : history) {
            try { Files.deleteIfExists(screenshotDir.resolve(entry.filename)); } catch (IOException ignored) {}
        }
        history.clear();
    }

    /**
     * Load existing screenshots from disk.
     */
    private void loadHistory() {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(screenshotDir, "screenshot_*.png")) {
            List<Path> files = new ArrayList<>();
            stream.forEach(files::add);
            files.sort((a, b) -> b.getFileName().toString().compareTo(a.getFileName().toString())); // newest first

            for (Path file : files) {
                if (history.size() >= MAX_HISTORY) break;
                ScreenshotEntry entry = new ScreenshotEntry();
                entry.filename = file.getFileName().toString();
                try {
                    entry.timestamp = Files.getLastModifiedTime(file).toMillis();
                } catch (IOException e) {
                    entry.timestamp = System.currentTimeMillis();
                }
                entry.source = "Loaded";
                entry.analysisResult = "";
                history.add(entry);
            }
        } catch (IOException ignored) {}
    }

    public Path getScreenshotDir() { return screenshotDir; }

    // -- Data class ---------------------------------------------------

    public static class ScreenshotEntry {
        public String filename;
        public long timestamp;
        public String source; // "Full Screen", "Region", "Clipboard", "File"
        public String analysisResult;

        public String getDisplayTime() {
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneId.systemDefault())
                    .format(DISPLAY_FMT);
        }

        @Override
        public String toString() {
            return "[" + getDisplayTime() + "] " + source
                    + (analysisResult.isEmpty() ? "" : " -- analyzed");
        }
    }
}
