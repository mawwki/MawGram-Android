#!/usr/bin/env python3
"""Execute inline-button material dispatch with independent window and chat modes."""
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else Path(__file__).resolve().parents[1]
SOURCE = ROOT / "TMessagesProj/src/main/java/org/telegram/ui/Cells/BotButton.java"
source = SOURCE.read_text()
start = source.index("        final BotInlineKeyboard.BackgroundColor bgColor")
end = source.index("\n//        boolean drawProgress", start)
material = source[start:end].replace("android.graphics.Color.alpha", "Color.alpha")

probe = """
class BotMaterialCheck {
    static final class View {}
    static final class Path {}
    static final class RectF {}
    static final class Paint {
        int color;
        void setColor(int value) { color = value; }
    }
    static final class Canvas {
        int fills, color;
        void drawPath(Path path, Paint paint) { fills++; color = paint.color; }
    }
    static final class Color {
        static int alpha(int color) { return color >>> 24; }
    }
    static final class BotInlineKeyboard {
        enum BackgroundColor { NONE, DANGER, SUCCESS, PRIMARY }
    }
    static final class Button {
        final BotInlineKeyboard.BackgroundColor color;
        Button(BotInlineKeyboard.BackgroundColor color) { this.color = color; }
        BotInlineKeyboard.BackgroundColor getColor() { return color; }
    }
    static final class Theme {
        static final int key_botKeyboard_button_danger = 1;
        static final int key_botKeyboard_button_success = 2;
        static final int key_botKeyboard_button_primary = 3;
        static final String key_paint_chatActionBackground = "service";
        static final Paint chat_actionBackgroundGradientDarkenPaint = new Paint();
        static final Paint service = new Paint();
        static final class ResourcesProvider {
            final boolean dark;
            ResourcesProvider(boolean dark) { this.dark = dark; }
            boolean isDark() { return dark; }
            boolean hasGradientService() { return false; }
        }
        static int getColor(int key, ResourcesProvider provider) { return 0xff224466 + key; }
        static Paint getThemePaint(String key, ResourcesProvider provider) { return service; }
        static boolean hasGradientService() { return false; }
        static int multAlpha(int color, float alpha) {
            return (color & 0xffffff) | Math.round(Color.alpha(color) * alpha) << 24;
        }
    }
    static final class MawGlass {
        static boolean enabled, globalDark;
        static Boolean backdropDark, rimDark;
        static int samples, rims;
        static boolean enabled() { return enabled; }
        static boolean isDarkTheme(Theme.ResourcesProvider provider) {
            return provider == null ? globalDark : provider.dark;
        }
        static int glassPanelColor(boolean dark) { return dark ? 0x30223344 : 0x50ddeeff; }
        static int withAlpha(int color, int alpha) { return (color & 0xffffff) | alpha << 24; }
        static void paintGlassBackdrop(Canvas canvas, View owner, Path path) {
            paintGlassBackdrop(canvas, owner, path, 1f, globalDark);
        }
        static void paintGlassBackdrop(Canvas canvas, View owner, Path path, float alpha, boolean dark) {
            if (alpha != 1f) throw new AssertionError("inline-button opacity");
            samples++;
            backdropDark = dark;
        }
        static void paintGlassRim(Canvas canvas, Path path, RectF rect, float alpha, boolean dark) {
            rims++;
            rimDark = dark;
        }
    }
    final Paint paint = new Paint();
    final Path path = new Path();
    Button buttonImpl;
    void draw(Canvas canvas, View owner, RectF rect, Theme.ResourcesProvider resourcesProvider) {
""" + material + """
    }
    public static void main(String[] args) {
        BotMaterialCheck button = new BotMaterialCheck();
        int cases = 0;
        for (boolean glass : new boolean[]{true, false}) {
            MawGlass.enabled = glass;
            for (boolean windowDark : new boolean[]{false, true}) {
                MawGlass.globalDark = windowDark;
                for (int chatMode : new int[]{-1, 0, 1}) {
                    Theme.ResourcesProvider provider = chatMode == -1 ? null : new Theme.ResourcesProvider(chatMode == 1);
                    boolean expectedDark = chatMode == -1 ? windowDark : chatMode == 1;
                    for (BotInlineKeyboard.BackgroundColor semantic : BotInlineKeyboard.BackgroundColor.values()) {
                        button.buttonImpl = new Button(semantic);
                        Canvas canvas = new Canvas();
                        MawGlass.samples = MawGlass.rims = 0;
                        MawGlass.backdropDark = MawGlass.rimDark = null;
                        Theme.service.color = 0xc8465566;
                        button.draw(canvas, new View(), new RectF(), provider);
                        cases++;
                        if (glass) {
                            if (MawGlass.samples != 1 || MawGlass.rims != 1 || canvas.fills != 1)
                                throw new AssertionError("material drawn more than once");
                            if (MawGlass.backdropDark != expectedDark || MawGlass.rimDark != expectedDark)
                                throw new AssertionError("windowDark=" + windowDark + " chatMode=" + chatMode
                                    + " semantic=" + semantic + " expectedDark=" + expectedDark
                                    + " backdropDark=" + MawGlass.backdropDark + " rimDark=" + MawGlass.rimDark);
                            int alpha = Color.alpha(canvas.color);
                            if (alpha < 36 || alpha > 81) throw new AssertionError("tint alpha=" + alpha);
                        } else if (MawGlass.samples != 0 || MawGlass.rims != 0) {
                            throw new AssertionError("Glass material used outside Glass style");
                        }
                        if (Theme.service.color != 0xc8465566) throw new AssertionError("shared service paint changed");
                    }
                }
            }
        }
        System.out.println("Inline button material passed (" + cases + " cases)");
    }
}
"""
with tempfile.TemporaryDirectory(prefix="maw-bot-material-") as directory:
    path = Path(directory) / "BotMaterialCheck.java"
    path.write_text(probe)
    subprocess.run(["java", str(path)], check=True)
