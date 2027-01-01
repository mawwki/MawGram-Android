#!/usr/bin/env python3
"""Run the real section paint dispatch with and without a profile theme provider."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
COMPONENTS = ROOT / 'TMessagesProj/src/main/java/org/telegram/ui/Components'
LIST = (COMPONENTS / 'RecyclerListView.java').read_text()
SCROLL = (COMPONENTS / 'SectionsScrollView.java').read_text()


def method(source, signature):
    start = source.index(signature)
    return source[start:source.index('\n    }', start) + 6]


# Exercise the rendering decision without the Android framework. The probe records
# who supplied pixels and which bounds and alpha reached the material renderer.
probe = """
class SectionCheck {
    static class Theme { static class ResourcesProvider {} }
    static class Paint { void setColor(int color) {} }
    static class Canvas {
        String pixels = "";
        int save() { return 1; }
        void translate(int x, int y) {}
        void restoreToCount(int save) {}
        void drawRect(float l, float t, float r, float b, Paint paint) { pixels += "solid"; }
        void expect(String test, String expected) {
            if (!pixels.equals(expected)) {
                failures.append(test).append(" expected ").append(expected).append(" got ").append(pixels).append("\\n");
            }
            pixels = "";
        }
    }
    static class RectF {
        float left, top, right, bottom;
        void set(float l, float t, float r, float b) { left = l; top = t; right = r; bottom = b; }
        boolean intersects(float l, float t, float r, float b) {
            return l < right && t < bottom && r > left && b > top;
        }
    }
    static class MawGlass {
        static boolean enabled, unified;
        static boolean enabled() { return enabled; }
        static boolean unifiedBackground() { return enabled && unified; }
        static void paintGlassSectionCard(Canvas c, RectF r, float top, float bottom, float alpha) {
            c.pixels += "detached";
        }
        static void paintGlassSectionCard(Canvas c, Object host, RectF r, float top, float bottom,
                                          float alpha, int... tint) {
            c.pixels += host == null ? "detached" : "glass " + r.top + " " + top + " " + bottom + " " + alpha;
        }
    }
    boolean useThemeSections;
    Theme.ResourcesProvider resourcesProvider;
    int getSectionColorForDecoration() { return 0xffaabbcc; }
    static void drawThemeSection(Canvas c, RectF r, float t, float b, float a, Theme.ResourcesProvider provider) {
        c.pixels += "theme";
    }
    static final StringBuilder failures = new StringBuilder();
"""
probe += method(LIST, 'public static void drawBackgroundRect(')
probe += method(LIST, 'public void drawBackgroundRect(')
if 'boolean usesGlassSections()' in LIST:
    probe += method(LIST, 'boolean usesGlassSections()')
probe += """
    static class Scroll {
        final int SECTION_VALUES_COUNT = 6;
        final float[] sections = {4, 0, 56, 20, 1, 8, 4, 62, 56, 90, .6f, 11};
        final int sectionsCount = sections.length;
        final RectF captureRect = new RectF(), cornerDst = new RectF();
        final Paint sectionPaint = new Paint();
        int getSectionColor(float a) { return 0xffeeddcc; }
        int getScrollX() { return 0; }
        int getScrollY() { return 40; }
        int getWidth() { return 60; }
        int getHeight() { return 80; }
"""
probe += method(SCROLL, 'private void drawSectionsBackgrounds(')
probe += """
    }
    public static void main(String[] args) {
        SectionCheck list = new SectionCheck();
        Canvas c = new Canvas();
        RectF rect = new RectF();
        rect.set(4, 3, 150, 60);
        for (boolean glass : new boolean[]{true,false}) {
            MawGlass.enabled = glass;
            for (boolean unified : new boolean[]{true,false}) {
                MawGlass.unified = unified;
                for (boolean profile : new boolean[]{true,false}) {
                    list.resourcesProvider = profile ? new Theme.ResourcesProvider() : null;
                    for (boolean themed : new boolean[]{false,true}) {
                        list.useThemeSections = themed;
                        list.drawBackgroundRect(c,rect,18,4,.75f);
                        c.expect((profile ? "profile" : "contacts") + " glass=" + glass + " unified=" + unified
                                 + " themed=" + themed, glass && !themed ? "glass 3.0 18.0 4.0 0.75" : "theme");
                    }
                }
                new Scroll().drawSectionsBackgrounds(c);
                c.expect("proxy settings glass=" + glass, glass ? "glass 22.0 11.0 11.0 0.6" : "solid");
            }
        }
        if (failures.length() != 0) throw new AssertionError(failures);
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp, 'SectionCheck.java')
    path.write_text(probe)
    subprocess.run(['java', str(path)], check=True)
print('Profile, contacts and scrolled settings section dispatch passed (20 cases)')
