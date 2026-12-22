package copilot;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Captures the screen and converts to base64 for vision model analysis.
 * Supports multi-monitor setups.
 *
 * macOS note: Requires Screen Recording permission in
 * System Settings -> Privacy & Security -> Screen Recording.
 * Without it, Robot.createScreenCapture() returns a blank gray image.
 */
public class ScreenCapture {

    /**
     * Capture the entire primary screen and return as base64 PNG.
     * Uses GraphicsDevice bounds for correct Retina/HiDPI handling.
     */
    public static String captureFullScreen() throws Exception {
        Robot robot = new Robot();
        // Use GraphicsDevice bounds instead of Toolkit -- works correctly on Retina
        GraphicsDevice primaryScreen = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
        Rectangle screenRect = primaryScreen.getDefaultConfiguration().getBounds();
        BufferedImage image = robot.createScreenCapture(screenRect);
        validateNotBlank(image);
        return toBase64(image);
    }

    /**
     * Capture ALL monitors combined into one image and return as base64 PNG.
     */
    public static String captureAllMonitors() throws Exception {
        Robot robot = new Robot();
        Rectangle totalBounds = getAllMonitorsBounds();
        BufferedImage image = robot.createScreenCapture(totalBounds);
        validateNotBlank(image);
        return toBase64(image);
    }

    /**
     * Capture a specific monitor by index and return as base64 PNG.
     * @param monitorIndex 0-based monitor index
     */
    public static String captureMonitor(int monitorIndex) throws Exception {
        GraphicsDevice[] devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
        if (monitorIndex < 0 || monitorIndex >= devices.length) {
            return captureFullScreen(); // fallback to primary
        }
        Robot robot = new Robot();
        Rectangle bounds = devices[monitorIndex].getDefaultConfiguration().getBounds();
        BufferedImage image = robot.createScreenCapture(bounds);
        validateNotBlank(image);
        return toBase64(image);
    }

    /**
     * Capture a specific region and return as base64 PNG.
     */
    public static String captureRegion(Rectangle region) throws Exception {
        Robot robot = new Robot();
        BufferedImage image = robot.createScreenCapture(region);
        validateNotBlank(image);
        return toBase64(image);
    }

    /**
     * List available monitors with their names and bounds.
     */
    public static List<MonitorInfo> listMonitors() {
        List<MonitorInfo> monitors = new ArrayList<>();
        GraphicsDevice[] devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
        for (int i = 0; i < devices.length; i++) {
            Rectangle bounds = devices[i].getDefaultConfiguration().getBounds();
            String name = "Monitor " + (i + 1) + " (" + bounds.width + "x" + bounds.height + ")";
            if (i == 0) name += " [Primary]";
            monitors.add(new MonitorInfo(i, name, bounds));
        }
        return monitors;
    }

    /**
     * Get the combined bounds of all monitors.
     */
    public static Rectangle getAllMonitorsBounds() {
        GraphicsDevice[] devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
        Rectangle total = new Rectangle();
        for (GraphicsDevice device : devices) {
            total = total.union(device.getDefaultConfiguration().getBounds());
        }
        return total;
    }

    /**
     * Check if the captured image is blank (all same color).
     * On macOS, missing Screen Recording permission causes Robot to return a uniform gray image.
     * @throws Exception if the image appears blank
     */
    private static void validateNotBlank(BufferedImage image) throws Exception {
        if (image == null || image.getWidth() == 0 || image.getHeight() == 0) {
            throw new Exception("Captured image is empty");
        }

        // Sample pixels across the image to check if it's uniform (blank)
        int firstPixel = image.getRGB(0, 0);
        int sampleCount = 0;
        int sameCount = 0;
        int step = Math.max(1, (image.getWidth() * image.getHeight()) / 100); // sample ~100 pixels

        for (int i = 0; i < image.getWidth() * image.getHeight(); i += step) {
            int x = i % image.getWidth();
            int y = i / image.getWidth();
            if (y >= image.getHeight()) break;
            sampleCount++;
            if (image.getRGB(x, y) == firstPixel) {
                sameCount++;
            }
        }

        // If >95% of sampled pixels are identical, the image is likely blank
        if (sampleCount > 0 && ((double) sameCount / sampleCount) > 0.95) {
            throw new Exception(
                    "Screen capture returned a blank image. On macOS, go to:\n"
                    + "System Settings -> Privacy & Security -> Screen Recording\n"
                    + "and enable it for the Java/terminal app running MeetingCopilot.\n"
                    + "Then restart the app.");
        }
    }

    /**
     * Convert BufferedImage to base64 PNG string.
     */
    private static String toBase64(BufferedImage image) throws Exception {
        // Resize if too large (save tokens and speed)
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

    /**
     * Monitor information record.
     */
    public record MonitorInfo(int index, String name, Rectangle bounds) {
        @Override
        public String toString() { return name; }
    }
}
