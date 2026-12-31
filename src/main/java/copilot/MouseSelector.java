package copilot;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.function.Consumer;

/**
 * Mouse-based screen region selector.
 * Creates a full-screen transparent overlay where the user can drag to select a region.
 * The selected region is captured, converted to base64, and passed to the callback.
 *
 * Usage: MouseSelector.select(callback) -- opens overlay, user drags, region captured.
 */
public class MouseSelector {

    /**
     * Open the selection overlay. User drags to select a region.
     * On completion, calls onCapture with the base64 PNG of the selected region.
     * On cancel (Escape or right-click), calls onCapture with null.
     */
    public static void select(Consumer<CaptureResult> onCapture) {
        SwingUtilities.invokeLater(() -> new SelectorOverlay(onCapture));
    }

    /**
     * Result of a mouse selection capture.
     */
    public static class CaptureResult {
        public final String base64Image;
        public final Rectangle region;
        public final String extractedText; // OCR placeholder -- set by caller

        public CaptureResult(String base64Image, Rectangle region) {
            this.base64Image = base64Image;
            this.region = region;
            this.extractedText = null;
        }
    }

    // -- Overlay window -----------------------------------------------

    private static class SelectorOverlay extends JWindow {
        private Point startPoint;
        private Point currentPoint;
        private boolean dragging = false;
        private final Consumer<CaptureResult> onCapture;
        private BufferedImage screenShot; // frozen screenshot for overlay

        SelectorOverlay(Consumer<CaptureResult> onCapture) {
            this.onCapture = onCapture;

            // Capture the screen first (frozen background)
            try {
                Robot robot = new Robot();
                Rectangle fullScreen = new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
                screenShot = robot.createScreenCapture(fullScreen);
            } catch (Exception e) {
                onCapture.accept(null);
                return;
            }

            // Full screen overlay
            GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
            Rectangle bounds = ge.getDefaultScreenDevice().getDefaultConfiguration().getBounds();
            setBounds(bounds);
            setAlwaysOnTop(true);

            // If stealth mode is active, make this overlay invisible to screen share too
            if (StealthMode.isActive()) {
                // Apply after the window is shown (needs a valid HWND)
                SwingUtilities.invokeLater(() -> StealthMode.applyToWindow(this));
            }

            // Glass pane for drawing
            JPanel overlay = new JPanel() {
                @Override
                protected void paintComponent(Graphics g) {
                    super.paintComponent(g);
                    Graphics2D g2 = (Graphics2D) g;

                    // Draw frozen screenshot
                    if (screenShot != null) {
                        g2.drawImage(screenShot, 0, 0, null);
                    }

                    // Semi-transparent dark overlay
                    g2.setColor(new Color(0, 0, 0, 100));
                    g2.fillRect(0, 0, getWidth(), getHeight());

                    // Draw selection rectangle
                    if (dragging && startPoint != null && currentPoint != null) {
                        Rectangle sel = getSelectionRect();
                        // Clear the selected area (show original screenshot)
                        if (screenShot != null) {
                            g2.setClip(sel);
                            g2.drawImage(screenShot, 0, 0, null);
                            g2.setClip(null);
                        }
                        // Selection border
                        g2.setColor(new Color(0xA7, 0x8B, 0xFA)); // purple
                        g2.setStroke(new BasicStroke(2));
                        g2.drawRect(sel.x, sel.y, sel.width, sel.height);
                        // Dimension label
                        String dims = sel.width + " x " + sel.height;
                        g2.setFont(new Font("SansSerif", Font.BOLD, 12));
                        g2.setColor(new Color(0xA7, 0x8B, 0xFA));
                        g2.drawString(dims, sel.x + 4, sel.y - 6);
                    }

                    // Instructions
                    g2.setFont(new Font("SansSerif", Font.PLAIN, 14));
                    g2.setColor(new Color(255, 255, 255, 200));
                    String msg = dragging ? "Release to capture" : "Drag to select region  *  ESC to cancel  *  Right-click to cancel";
                    FontMetrics fm = g2.getFontMetrics();
                    g2.drawString(msg, (getWidth() - fm.stringWidth(msg)) / 2, 30);

                    // Crosshair cursor lines
                    if (!dragging && currentPoint != null) {
                        g2.setColor(new Color(255, 255, 255, 60));
                        g2.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{4, 4}, 0));
                        g2.drawLine(currentPoint.x, 0, currentPoint.x, getHeight());
                        g2.drawLine(0, currentPoint.y, getWidth(), currentPoint.y);
                    }
                }
            };
            overlay.setOpaque(false);
            overlay.setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
            setContentPane(overlay);

            // Mouse listeners
            overlay.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isRightMouseButton(e)) {
                        cancel();
                        return;
                    }
                    startPoint = e.getPoint();
                    dragging = true;
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (dragging && startPoint != null) {
                        dragging = false;
                        Rectangle sel = getSelectionRect();
                        if (sel.width > 10 && sel.height > 10) {
                            captureRegion(sel);
                        } else {
                            cancel(); // too small
                        }
                    }
                }
            });

            overlay.addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    currentPoint = e.getPoint();
                    overlay.repaint();
                }

                @Override
                public void mouseMoved(MouseEvent e) {
                    currentPoint = e.getPoint();
                    overlay.repaint();
                }
            });

            // Escape to cancel
            overlay.addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                        cancel();
                    }
                }
            });
            overlay.setFocusable(true);
            overlay.requestFocusInWindow();

            setVisible(true);
            overlay.requestFocusInWindow();
        }

        private Rectangle getSelectionRect() {
            int x = Math.min(startPoint.x, currentPoint.x);
            int y = Math.min(startPoint.y, currentPoint.y);
            int w = Math.abs(currentPoint.x - startPoint.x);
            int h = Math.abs(currentPoint.y - startPoint.y);
            return new Rectangle(x, y, w, h);
        }

        private void captureRegion(Rectangle region) {
            dispose();
            try {
                // Extract region from the frozen screenshot
                BufferedImage regionImage = screenShot.getSubimage(
                        Math.max(0, region.x), Math.max(0, region.y),
                        Math.min(region.width, screenShot.getWidth() - region.x),
                        Math.min(region.height, screenShot.getHeight() - region.y));

                // Resize if too large
                int maxWidth = 1280;
                if (regionImage.getWidth() > maxWidth) {
                    double scale = (double) maxWidth / regionImage.getWidth();
                    int newH = (int) (regionImage.getHeight() * scale);
                    BufferedImage resized = new BufferedImage(maxWidth, newH, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = resized.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(regionImage, 0, 0, maxWidth, newH, null);
                    g.dispose();
                    regionImage = resized;
                }

                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(regionImage, "png", baos);
                String base64 = Base64.getEncoder().encodeToString(baos.toByteArray());

                onCapture.accept(new CaptureResult(base64, region));
            } catch (Exception e) {
                System.err.println("[MouseSelector] Capture failed: " + e.getMessage());
                onCapture.accept(null);
            }
        }

        private void cancel() {
            dispose();
            onCapture.accept(null);
        }
    }
}
