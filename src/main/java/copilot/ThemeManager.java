package copilot;

import java.awt.Color;

/**
 * Manages UI themes. Each theme defines the color palette.
 */
public class ThemeManager {

    public enum Theme {
        DARK("Dark Glass", "Default dark glassmorphism"),
        MIDNIGHT("Midnight Blue", "Deep blue tones"),
        FOREST("Forest", "Dark green accent"),
        ROSE("Rose", "Warm rose/pink accent"),
        OCEAN("Ocean", "Teal/cyan accent");

        public final String label;
        public final String description;
        Theme(String label, String description) {
            this.label = label;
            this.description = description;
        }
        @Override public String toString() { return label; }
    }

    public static class Colors {
        public final Color bgGlass;
        public final Color bgCard;
        public final Color bgInput;
        public final Color fgText;
        public final Color fgDim;
        public final Color accent;
        public final Color green;
        public final Color blue;
        public final Color yellow;
        public final Color red;
        public final Color orange;
        public final Color border;

        public Colors(Color bgGlass, Color bgCard, Color bgInput, Color fgText, Color fgDim,
                      Color accent, Color green, Color blue, Color yellow, Color red, Color orange, Color border) {
            this.bgGlass = bgGlass; this.bgCard = bgCard; this.bgInput = bgInput;
            this.fgText = fgText; this.fgDim = fgDim; this.accent = accent;
            this.green = green; this.blue = blue; this.yellow = yellow;
            this.red = red; this.orange = orange; this.border = border;
        }
    }

    private static Theme current = Theme.DARK;

    public static void setTheme(Theme theme) { current = theme; }
    public static Theme getTheme() { return current; }

    public static Colors getColors() {
        return switch (current) {
            case DARK -> new Colors(
                    new Color(15, 15, 25, 140), new Color(30, 30, 50, 100), new Color(40, 40, 65, 120),
                    new Color(0xE8, 0xEA, 0xED), new Color(0x8B, 0x8D, 0x97),
                    new Color(0xA7, 0x8B, 0xFA), // purple
                    new Color(0x4A, 0xDE, 0x80), new Color(0x60, 0xA5, 0xFA),
                    new Color(0xFB, 0xBF, 0x24), new Color(0xF8, 0x71, 0x71),
                    new Color(0xFB, 0x92, 0x3C), new Color(255, 255, 255, 20));
            case MIDNIGHT -> new Colors(
                    new Color(10, 15, 35, 150), new Color(20, 30, 60, 110), new Color(30, 40, 75, 130),
                    new Color(0xE0, 0xE8, 0xF0), new Color(0x7A, 0x85, 0x9E),
                    new Color(0x64, 0x9E, 0xFA), // blue accent
                    new Color(0x4A, 0xDE, 0x80), new Color(0x64, 0x9E, 0xFA),
                    new Color(0xFB, 0xBF, 0x24), new Color(0xF8, 0x71, 0x71),
                    new Color(0xFB, 0x92, 0x3C), new Color(100, 130, 200, 30));
            case FOREST -> new Colors(
                    new Color(10, 20, 15, 150), new Color(20, 40, 30, 110), new Color(30, 55, 40, 130),
                    new Color(0xE0, 0xF0, 0xE5), new Color(0x7A, 0x9E, 0x85),
                    new Color(0x4A, 0xDE, 0x80), // green accent
                    new Color(0x4A, 0xDE, 0x80), new Color(0x60, 0xA5, 0xFA),
                    new Color(0xFB, 0xBF, 0x24), new Color(0xF8, 0x71, 0x71),
                    new Color(0xFB, 0x92, 0x3C), new Color(100, 200, 130, 25));
            case ROSE -> new Colors(
                    new Color(25, 12, 18, 150), new Color(45, 25, 35, 110), new Color(60, 35, 48, 130),
                    new Color(0xF0, 0xE5, 0xEB), new Color(0x9E, 0x7A, 0x8B),
                    new Color(0xF4, 0x72, 0xB6), // rose accent
                    new Color(0x4A, 0xDE, 0x80), new Color(0x60, 0xA5, 0xFA),
                    new Color(0xFB, 0xBF, 0x24), new Color(0xF8, 0x71, 0x71),
                    new Color(0xFB, 0x92, 0x3C), new Color(200, 100, 150, 25));
            case OCEAN -> new Colors(
                    new Color(10, 20, 25, 150), new Color(20, 40, 50, 110), new Color(30, 55, 65, 130),
                    new Color(0xE0, 0xF0, 0xF5), new Color(0x7A, 0x9E, 0xA5),
                    new Color(0x22, 0xD3, 0xEE), // cyan accent
                    new Color(0x4A, 0xDE, 0x80), new Color(0x22, 0xD3, 0xEE),
                    new Color(0xFB, 0xBF, 0x24), new Color(0xF8, 0x71, 0x71),
                    new Color(0xFB, 0x92, 0x3C), new Color(50, 200, 230, 25));
        };
    }
}
