#!/usr/bin/env python3
"""Exercise the pager's real visibility math without a device or Android runtime."""
from pathlib import Path
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "TMessagesProj/src/main/java"
pager = (JAVA / "org/telegram/ui/Components/ViewPagerFixed.java").read_text()
start = pager.index("public float getPositionVisibility(")
end = pager.index("protected float getAvailableTranslationX()", start)
source = """
class PagerCheck {
    static class View {
        static final int VISIBLE = 0, GONE = 8;
        float x;
        int visibility;
        float getTranslationX() { return x; }
        int getVisibility() { return visibility; }
    }
    static class MathUtils {
        static float clamp(float x, float lo, float hi) { return Math.max(lo, Math.min(x, hi)); }
    }
    static class Utilities {
        static float clamp(float x, float hi, float lo) { return MathUtils.clamp(x, lo, hi); }
    }
    int currentPosition, nextPosition, width;
    boolean materialScroll;
    float currentProgress;
    int getCurrentPosition() { return currentPosition; }
    int getMeasuredWidth() { return width; }
    float getAvailableTranslationX() { return width; }
    View[] viewPages = {new View(), new View()};
""" + pager[start:end] + """
    void check(int tab, float expected) {
        float visibility = getPositionVisibility(tab);
        if (visibility != expected) throw new AssertionError("tab=" + tab + " expected=" + expected + " got=" + visibility);
    }
    void test() {
        nextPosition = 2;
        check(0, 1);
        check(2, 0);
        width = 100;
        for (int step : new int[] {0, 25, 50, 75, 100, 75, 0}) {
            viewPages[0].x = -step;
            viewPages[1].x = 100 - step;
            check(1, 0);
            check(0, 1 - step / 100f);
            check(2, step / 100f);
        }
        currentPosition = 3;
        nextPosition = 0;
        viewPages[0].x = 50;
        viewPages[1].x = -50;
        check(3, .5f);
        check(0, .5f);
        check(2, 0);
        check(1, 0);
        materialScroll = true;
        viewPages[0].x = viewPages[1].x = 0;
        for (int step : new int[] {0, 25, 50, 75, 100, 75, 0}) {
            currentProgress = step / 100f;
            check(3, 1 - currentProgress);
            check(0, currentProgress);
            check(2, 0);
            check(1, 0);
        }
        viewPages[1].visibility = View.GONE;
        check(0, 0);
        viewPages[1] = null;
        check(0, 0);
    }
    public static void main(String[] args) { new PagerCheck().test(); }
}
"""
with tempfile.TemporaryDirectory(dir=ROOT) as tmp:
    (Path(tmp) / "PagerCheck.java").write_text(source)
    subprocess.run(["javac", "PagerCheck.java"], cwd=tmp, check=True)
    subprocess.run(["java", "PagerCheck"], cwd=tmp, check=True)
print("Glass pager visibility passed")
