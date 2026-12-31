package copilot;

import com.sun.jna.Native;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowEvent;

/**
 * Full stealth mode -- invisible on screen share (Windows), compact on Mac.
 *
 * Windows features:
 * 1. Invisible on screen share (WDA_EXCLUDEFROMCAPTURE) -- Zoom/Teams/Meet can't see it
 * 2. Hidden from taskbar and Alt+Tab (WS_EX_TOOLWINDOW)
 * 3. Blank window title
 * 4. No focus stealing (doesn't pull focus from meeting app)
 * 5. Default cursor everywhere (no hand/text cursor visible)
 *
 * macOS: Compact mode + transparency (no native screen capture exclusion API)
 */
public class StealthMode {

    private static final boolean IS_WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");
    private static boolean stealthActive = false;
    private static long cachedHwnd = 0;
    private static final java.util.Set<Long> stealthAppliedWindows = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Apply screen-share invisibility to any Window (not just the main JFrame).
     * Used for overlay windows like MouseSelector that appear during stealth.
     */
    public static void applyToWindow(Window window) {
        if (!IS_WINDOWS || !stealthActive) return;
        try {
            long hwnd = 0;
            try { hwnd = com.sun.jna.Native.getComponentID(window); } catch (Throwable ignored) {}

            if (hwnd != 0 && !stealthAppliedWindows.contains(hwnd)) {
                boolean ok = getUser32().SetWindowDisplayAffinity(hwnd, 0x11); // WDA_EXCLUDEFROMCAPTURE
                if (!ok) {
                    getUser32().SetWindowDisplayAffinity(hwnd, 0x01); // WDA_MONITOR fallback
                }
                stealthAppliedWindows.add(hwnd);
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Install a global listener that auto-applies stealth to ALL new windows
     * (JOptionPane dialogs, JDialog, JWindow, etc.) while stealth is active.
     * Call once at app startup.
     */
    public static void installGlobalWindowStealth() {
        if (!IS_WINDOWS) return;

        // Force all popup menus and tooltips to use heavyweight windows
        // so we can apply WDA_EXCLUDEFROMCAPTURE to them
        javax.swing.JPopupMenu.setDefaultLightWeightPopupEnabled(false);
        javax.swing.ToolTipManager.sharedInstance().setLightWeightPopupEnabled(false);

        // Catch all window events: dialogs, popups, combo dropdowns, etc.
        Toolkit.getDefaultToolkit().addAWTEventListener(event -> {
            if (!stealthActive) return;
            int id = event.getID();
            if (id == WindowEvent.WINDOW_OPENED || id == WindowEvent.WINDOW_ACTIVATED
                    || id == WindowEvent.WINDOW_GAINED_FOCUS) {
                Window w = ((WindowEvent) event).getWindow();
                new Thread(() -> {
                    try { Thread.sleep(30); } catch (InterruptedException ignored) {}
                    java.awt.EventQueue.invokeLater(() -> applyToWindow(w));
                }, "StealthApply").start();
            }
        }, AWTEvent.WINDOW_EVENT_MASK);

        System.out.println("[Stealth] Global window stealth listener installed (heavyweight popups forced)");
    }

    private static javax.swing.Timer stealthPollingTimer;

    /**
     * Enable full stealth -- all features.
     */
    public static boolean enable(JFrame frame) {
        stealthActive = true;

        if (IS_WINDOWS) {
            // IMPORTANT: Find window handle BEFORE changing title
            cachedHwnd = findWindowHandle(frame);
            enableScreenShareInvisibility(frame);
            hideFromTaskbar(frame);

            // Start a polling timer that continuously applies stealth to ALL visible windows.
            // This catches popup menus, combo dropdowns, dialogs -- everything.
            if (stealthPollingTimer == null) {
                stealthPollingTimer = new javax.swing.Timer(200, e -> {
                    if (!stealthActive) return;
                    for (Window w : Window.getWindows()) {
                        if (w.isShowing()) {
                            applyToWindow(w);
                        }
                    }
                });
                stealthPollingTimer.start();
            }
        }

        // No tab-switching detection
        frame.setAutoRequestFocus(false);
        frame.setFocusableWindowState(true);

        // Default cursor everywhere
        frame.setCursor(Cursor.getDefaultCursor());
        setDefaultCursorRecursive(frame);

        // Blank title
        frame.setTitle(" ");

        System.out.println("[Stealth] [OK]  All stealth features enabled"
                + (IS_WINDOWS ? " (Windows screen-share invisible)" : " (macOS compact mode)"));
        return true;
    }

    /**
     * Disable stealth -- restore normal behavior.
     */
    public static boolean disable(JFrame frame) {
        stealthActive = false;

        if (IS_WINDOWS) {
            disableScreenShareInvisibility(frame);
            // Stop the polling timer
            if (stealthPollingTimer != null) {
                stealthPollingTimer.stop();
                stealthPollingTimer = null;
            }
            // Remove stealth from all windows
            for (Window w : Window.getWindows()) {
                try {
                    long hwnd = com.sun.jna.Native.getComponentID(w);
                    if (hwnd != 0) {
                        getUser32().SetWindowDisplayAffinity(hwnd, 0x00);
                    }
                } catch (Throwable ignored) {}
            }
        }

        frame.setAutoRequestFocus(true);
        frame.setTitle("MeetingCopilot");

        System.out.println("[Stealth] Stealth disabled");
        return true;
    }

    public static boolean isActive() {
        return stealthActive;
    }

    public static boolean isWindows() {
        return IS_WINDOWS;
    }

    // -- Feature 1: Screen share invisibility (Windows) ---------------

    private static void enableScreenShareInvisibility(JFrame frame) {
        try {
            long hwnd = cachedHwnd != 0 ? cachedHwnd : findWindowHandle(frame);
            if (hwnd == 0) {
                System.err.println("[Stealth] Could not find window handle -- screen share invisibility unavailable");
                return;
            }

            // Try WDA_EXCLUDEFROMCAPTURE first (Windows 10 2004+ / Build 19041+)
            // This makes the window COMPLETELY invisible to ALL screen capture:
            // Zoom, Teams, Meet, OBS, Win+Shift+S, any screen recorder
            boolean ok = getUser32().SetWindowDisplayAffinity(hwnd, 0x11); // WDA_EXCLUDEFROMCAPTURE

            if (!ok) {
                // Fallback to WDA_MONITOR (older Windows 10)
                // Shows black content area instead of invisible -- still hides actual content
                ok = getUser32().SetWindowDisplayAffinity(hwnd, 0x01); // WDA_MONITOR
                if (ok) {
                    System.out.println("[Stealth] Screen capture exclusion: [OK]  (WDA_MONITOR fallback -- content blacked out)");
                } else {
                    System.err.println("[Stealth] Screen capture exclusion: [FAIL] Failed");
                    System.err.println("[Stealth] Requires Windows 10 version 2004 (May 2020 Update) or newer");
                }
            } else {
                System.out.println("[Stealth] Screen capture exclusion: [OK]  (WDA_EXCLUDEFROMCAPTURE -- fully invisible)");
            }
        } catch (Throwable e) {
            System.err.println("[Stealth] Screen invisibility failed: " + e.getMessage());
        }
    }

    private static void disableScreenShareInvisibility(JFrame frame) {
        try {
            long hwnd = cachedHwnd != 0 ? cachedHwnd : findWindowHandle(frame);
            if (hwnd != 0) {
                getUser32().SetWindowDisplayAffinity(hwnd, 0x00); // WDA_NONE -- visible again
            }
        } catch (Throwable ignored) {}
    }

    // -- Feature 2: Hide from taskbar and Alt+Tab (Windows) -----------

    private static void hideFromTaskbar(JFrame frame) {
        try {
            long hwnd = cachedHwnd != 0 ? cachedHwnd : findWindowHandle(frame);
            if (hwnd != 0) {
                long style = getUser32().GetWindowLongA(hwnd, -20); // GWL_EXSTYLE
                // WS_EX_TOOLWINDOW (0x80) -- hides from Alt+Tab and taskbar
                // Remove WS_EX_APPWINDOW (0x40000)
                style = (style | 0x80L) & ~0x40000L;
                getUser32().SetWindowLongA(hwnd, -20, style);
                // Refresh window to apply style change
                getUser32().ShowWindow(hwnd, 0); // SW_HIDE
                getUser32().ShowWindow(hwnd, 5); // SW_SHOW
                System.out.println("[Stealth] Taskbar + Alt+Tab hiding: [OK] ");
            }
        } catch (Throwable e) {
            System.err.println("[Stealth] Taskbar hiding failed: " + e.getMessage());
        }
    }

    // -- Feature 5: Default cursor everywhere -------------------------

    private static void setDefaultCursorRecursive(Container container) {
        Cursor defaultCursor = Cursor.getDefaultCursor();
        for (Component comp : container.getComponents()) {
            comp.setCursor(defaultCursor);
            if (comp instanceof Container) {
                setDefaultCursorRecursive((Container) comp);
            }
        }
    }

    // -- Window handle finder (two methods for reliability) -----------

    private static long findWindowHandle(JFrame frame) {
        // Method 1: JNA Native.getComponentID -- most reliable for Swing windows
        try {
            long hwnd = Native.getComponentID(frame);
            if (hwnd != 0) return hwnd;
        } catch (Throwable ignored) {}

        // Method 2: EnumWindows with title search -- fallback
        final long[] result = {0};
        String title = frame.getTitle();
        if (title == null || title.isBlank()) title = "MeetingCopilot";
        String searchTitle = title;

        try {
            getUser32().EnumWindows((hwnd, data) -> {
                byte[] buf = new byte[512];
                getUser32().GetWindowTextA(hwnd, buf, 512);
                String text = new String(buf).trim();
                if (!text.isEmpty() && (text.contains(searchTitle) || text.contains("MeetingCopilot"))) {
                    result[0] = hwnd;
                    return false;
                }
                return true;
            }, 0);
        } catch (Throwable ignored) {}

        return result[0];
    }

    // -- JNA interface (Windows only, lazy loaded) --------------------
    // Only loaded when first accessed. All callers check IS_WINDOWS first,
    // so on macOS this class is never loaded and user32.dll is never referenced.

    private static User32Stealth getUser32() {
        if (!IS_WINDOWS) return null;
        return User32StealthHolder.INSTANCE;
    }

    private static class User32StealthHolder {
        static final User32Stealth INSTANCE = Native.load("user32", User32Stealth.class);
    }

    public interface User32Stealth extends com.sun.jna.Library {
        boolean SetWindowDisplayAffinity(long hwnd, int dwAffinity);
        boolean EnumWindows(WndEnumProc lpEnumFunc, long lParam);
        int GetWindowTextA(long hwnd, byte[] lpString, int nMaxCount);
        long GetWindowLongA(long hwnd, int nIndex);
        long SetWindowLongA(long hwnd, int nIndex, long dwNewLong);
        boolean ShowWindow(long hwnd, int nCmdShow);

        interface WndEnumProc extends com.sun.jna.Callback {
            boolean callback(long hwnd, long lParam);
        }
    }
}
