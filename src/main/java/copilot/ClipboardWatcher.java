package copilot;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.datatransfer.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.Base64;
import java.util.function.Consumer;

/**
 * Detects screenshots from two sources:
 * 1. Clipboard -- Win+Shift+S (Windows) copies to clipboard
 * 2. File watcher -- Cmd+Shift+4 (Mac) saves to Desktop
 *
 * Both are monitored simultaneously.
 */
public class ClipboardWatcher {

    private final Consumer<String> onImageCaptured;
    private final Consumer<String> statusCallback;
    private volatile boolean running = false;
    private volatile long lastProcessedTime = 0;
    private static final long COOLDOWN_MS = 10000; // 10 second cooldown

    public ClipboardWatcher(Consumer<String> onImageCaptured, Consumer<String> statusCallback) {
        this.onImageCaptured = onImageCaptured;
        this.statusCallback = statusCallback;
    }

    public void start() {
        running = true;
        lastProcessedTime = System.currentTimeMillis();

        boolean isWindows = System.getProperty("os.name", "").toLowerCase().contains("win");

        if (isWindows) {
            // Windows: Win+Shift+S goes to clipboard -- watch clipboard
            startClipboardWatcher();
        }

        // Both platforms: watch Desktop + Screenshots folders for .png files
        startFileWatcher();

        String shortcut = isWindows ? "Win+Shift+S" : "Cmd+Shift+4";
        statusCallback.accept("[[Screenshot] Ready -- " + shortcut + " for screenshot, or [Screenshot] button]");
    }

    /**
     * Windows clipboard watcher -- detects Win+Shift+S screenshots.
     */
    private void startClipboardWatcher() {
        Thread t = new Thread(() -> {
            long lastClipHash = 0;
            while (running) {
                try {
                    Thread.sleep(2000);
                    Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
                    if (clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
                        Image img = (Image) clipboard.getData(DataFlavor.imageFlavor);
                        if (img != null) {
                            long hash = computeImageHash(img);
                            if (hash != lastClipHash && hash != 0) {
                                lastClipHash = hash;
                                if (System.currentTimeMillis() - lastProcessedTime > COOLDOWN_MS) {
                                    lastProcessedTime = System.currentTimeMillis();
                                    BufferedImage buffered = toBufferedImage(img);
                                    String base64 = toBase64(buffered);
                                    statusCallback.accept("[[Screenshot] Clipboard screenshot detected]");
                                    onImageCaptured.accept(base64);
                                }
                            }
                        }
                    }
                } catch (Exception ignored) {
                    // Clipboard may be locked
                }
            }
        }, "ClipboardWatcher");
        t.setDaemon(true);
        t.start();
    }

    /**
     * File watcher -- detects Mac screenshots saved to Desktop.
     * Also watches Windows Pictures/Screenshots folder.
     */
    private void startFileWatcher() {
        Thread t = new Thread(() -> {
            try {
                WatchService watcher = FileSystems.getDefault().newWatchService();

                // Watch Desktop
                Path desktop = Path.of(System.getProperty("user.home"), "Desktop");
                if (Files.isDirectory(desktop)) {
                    desktop.register(watcher, StandardWatchEventKinds.ENTRY_CREATE);
                }

                // Watch Windows Screenshots folder
                Path winSS = Path.of(System.getProperty("user.home"), "Pictures", "Screenshots");
                if (Files.isDirectory(winSS)) {
                    winSS.register(watcher, StandardWatchEventKinds.ENTRY_CREATE);
                }

                while (running) {
                    WatchKey key = watcher.poll(2, java.util.concurrent.TimeUnit.SECONDS);
                    if (key == null) continue;

                    Path watchedDir = (Path) key.watchable();

                    for (WatchEvent<?> event : key.pollEvents()) {
                        if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE) {
                            Path newFile = watchedDir.resolve((Path) event.context());
                            String name = newFile.getFileName().toString().toLowerCase();

                            if (name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")) {
                                // Cooldown check
                                if (System.currentTimeMillis() - lastProcessedTime > COOLDOWN_MS) {
                                    Thread.sleep(500); // wait for file to finish writing
                                    lastProcessedTime = System.currentTimeMillis();
                                    processScreenshotFile(newFile);
                                }
                            }
                        }
                    }
                    key.reset();
                }
            } catch (Exception e) {
                if (running) statusCallback.accept("[[Screenshot] File watcher error: " + e.getMessage() + "]");
            }
        }, "FileWatcher");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Take a screenshot programmatically -- works on all platforms.
     */
    public void captureNow() {
        new Thread(() -> {
            try {
                String base64 = ScreenCapture.captureFullScreen();
                statusCallback.accept("[[Screenshot] Screen captured -- analyzing...]");
                onImageCaptured.accept(base64);
            } catch (Exception e) {
                statusCallback.accept("[[Screenshot] Capture failed: " + e.getMessage() + "]");
            }
        }, "ManualCapture").start();
    }

    private void processScreenshotFile(Path file) {
        try {
            BufferedImage image = ImageIO.read(file.toFile());
            if (image != null) {
                statusCallback.accept("[[Screenshot] Screenshot: " + file.getFileName() + "]");
                String base64 = toBase64(image);
                onImageCaptured.accept(base64);
            }
        } catch (Exception e) {
            statusCallback.accept("[[Screenshot] Failed to read: " + e.getMessage() + "]");
        }
    }

    private long computeImageHash(Image img) {
        try {
            BufferedImage bi = toBufferedImage(img);
            long hash = (long) bi.getWidth() * 100003 + (long) bi.getHeight() * 100019;
            int step = Math.max(1, (bi.getWidth() * bi.getHeight()) / 30);
            for (int i = 0; i < bi.getWidth() * bi.getHeight(); i += step) {
                int x = i % bi.getWidth();
                int y = i / bi.getWidth();
                hash = hash * 31 + bi.getRGB(x, y);
            }
            return hash;
        } catch (Exception e) {
            return 0;
        }
    }

    private BufferedImage toBufferedImage(Image img) {
        if (img instanceof BufferedImage bi) return bi;
        BufferedImage buffered = new BufferedImage(
                img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = buffered.createGraphics();
        g.drawImage(img, 0, 0, null);
        g.dispose();
        return buffered;
    }

    private String toBase64(BufferedImage image) throws Exception {
        int maxWidth = 1280;
        if (image.getWidth() > maxWidth) {
            double scale = (double) maxWidth / image.getWidth();
            int newH = (int) (image.getHeight() * scale);
            BufferedImage resized = new BufferedImage(maxWidth, newH, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = resized.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, 0, 0, maxWidth, newH, null);
            g.dispose();
            image = resized;
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    public void stop() {
        running = false;
    }
}
