#!/usr/bin/env python3
"""Exercise the composer's real icon transformations on the host JVM."""
import re
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image

MAIN = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main"
VIEW = (MAIN / "java/org/telegram/ui/Components/ChatActivityEnterView.java").read_text()
ICON = re.search(r"sendButton = new SendButton\(context, isInScheduleMode\(\) \? R.drawable.input_schedule : R.drawable.(\w+)", VIEW)[1]
RECORD = re.search(r"sendDrawable = getResources\(\).getDrawable\(R.drawable.(\w+)\)", VIEW)[1]


def extract(start, stop):
    i = VIEW.index(start)
    return VIEW[i:VIEW.index(stop, i)]


class ComposerLogo(unittest.TestCase):
    def test_resource(self):
        self.assertEqual(ICON, RECORD, "text and locked recordings must send with the same mark")
        item = ET.parse(MAIN / "res/drawable" / (ICON + ".xml")).find("item")
        android = "{http://schemas.android.com/apk/res/android}"
        self.assertEqual(item.get(android + "drawable"), "@drawable/maw_send_mark")
        self.assertEqual(item.get(android + "width"), "22dp")
        self.assertEqual(item.get(android + "height"), "22dp")
        self.assertNotIn("drawableColorFilter(this, sendDrawable,", VIEW)
        self.assertIn("R.drawable.input_done", VIEW)
        self.assertIn("R.drawable.input_mic_pressed", VIEW)
        self.assertIn("R.drawable.input_video_pressed", VIEW)

    def test_contour(self):
        with Image.open(MAIN / "res/drawable-nodpi/maw_send_mark.png") as image:
            # Transparent pixels in the canvas must not affect alignment. Compare
            # both outermost alpha and the hard silhouette, ignoring antialiasing.
            alpha = image.getchannel("A")
            self.assertEqual(image.width, image.height)
            for threshold in (0, 127):
                left, top, right, bottom = alpha.point(lambda a: 255 if a > threshold else 0).getbbox()
                self.assertEqual((left + right, top + bottom), image.size)
            self.assertEqual(alpha.getbbox()[2] - alpha.getbbox()[0], image.width)
            # A silver gradient need not be symmetric. Verify the optical center
            # against the gray fill as well as the center of the alpha mask.
            total = cx = cy = 0
            for y in range(image.height):
                for x in range(image.width):
                    red, green, blue, a = image.getpixel((x, y))
                    if a:
                        self.assertEqual(red, green)
                        self.assertEqual(red, blue)
                        contrast = a * (red - 0x70)
                        total += contrast
                        cx += contrast * (x + .5)
                        cy += contrast * (y + .5)
            self.assertGreater(total, 0)
            self.assertLess(abs(cx / total / image.width - .5) * 22, .3)
            self.assertLess(abs(cy / total / image.height - .5) * 22, .3)

    def test_motion(self):
        size = extract("private int circleWidth = -1", "private int scrimViewBackgroundColor")
        background = extract("private void checkBackgroundRect() {", "\n    }\n")
        record = extract("public void drawIcon(Canvas canvas, int cx, int cy, float alpha)", "@Override")
        appear = extract("if (openProgress < 1) {", "final float cy, h;")
        # Capture canvas transforms in dp. A square's circumscribed radius
        # bounds every rotated corner, including during overshoot.
        source = """
class SendMotion {
    static class R { static class drawable { static final int maw_send_logo = 1; } }
    static class View { static final int GONE=8; void setAlpha(float a) {} }
    static class RectF {
        float left, top, right, bottom;
        void set(float l, float t, float r, float b) { left=l; top=t; right=r; bottom=b; }
        void set(RectF r) { set(r.left,r.top,r.right,r.bottom); }
        float width() { return right-left; }
        float height() { return bottom-top; }
        float centerX() { return (left+right)/2; }
        float centerY() { return (top+bottom)/2; }
        float getCurrentWidth() { return 0; }
    }
    static class Canvas {
        double x, y, scale = 1;
        void save() {}
        void restore() {}
        void translate(float x, float y) { this.x=x; this.y=y; }
        void rotate(float degrees, float x, float y) {}
        void scale(float x, float y, float cx, float cy) { assert x==y; scale=x; }
    }
    static class Drawable {
        int opacity, left, top, right, bottom;
        void setAlpha(int a) { opacity=a; }
        void setBounds(int l, int t, int r, int b) { left=l; top=t; right=r; bottom=b; }
        void draw(Canvas c) {}
        int getIntrinsicWidth() { return 22; }
        int getIntrinsicHeight() { return 22; }
        Drawable getBounds() { return this; }
        int centerX() { return (left+right)/2; }
        int centerY() { return (top+bottom)/2; }
    }
    Drawable sendDrawable = new Drawable(), micDrawable = new Drawable(), cameraDrawable = new Drawable();
    RectF sendRect = new RectF();
    boolean locked;
    float progressToSendButton=1;
    boolean isSendButtonVisible() { return locked; }
    boolean isInVideoMode() { return false; }
    View audioVideoSendButton = new View();
    boolean canceledByGesture;
    float slideToCancelProgress;
    void checkDrawables() {}
    void setVisibility(int visibility) {}
    int dp(int v) { return v; }
    float dpf2(int v) { return v; }
    float lerp(float a, float b, float t) { return a+(b-a)*t; }
    int resId = R.drawable.maw_send_logo, measuredHeight;
    boolean centeredBackground, isNewDesignSendButton=true;
    RectF priceText=new RectF(), backgroundRect=new RectF();
    float circlePadX, circlePadY, sameWidthFactor;
    int getMeasuredHeight() { return measuredHeight; }
    int getMeasuredWidth() { return 100; }
""" + size.replace("@Override", "") + background + record + """
    void checkGeometry() {
        for (int height : new int[]{48,44}) {
            measuredHeight = height;
            checkBackgroundRect();
            RectF bounds = new RectF();
            getBounds(bounds);
            for (RectF rect : new RectF[]{backgroundRect, bounds}) {
                assert rect.width()==44 && rect.height()==44 : "expected 44dp, got " + rect.width();
                assert rect.centerX()==78 && rect.centerY()==height/2f : "scrim or circle shifted";
            }
            assert getCircleWidth()==44 && getCircleHeight()==44 : "touch size";
        }
        measuredHeight = 48;
        resId = 2; // Editing and scheduling keep the original size.
        checkBackgroundRect();
        assert backgroundRect.width()==40 && backgroundRect.height()==40;
        assert getCircleWidth()==40 && getCircleHeight()==40;
        setCircleSize(52,38);
        assert getCircleWidth()==52 && getCircleHeight()==38;
        for (Drawable icon : new Drawable[]{sendDrawable,micDrawable}) {
            locked = icon==sendDrawable;
            drawIcon(new Canvas(), 60, 80, 1f);
            int size = locked ? 22 : 24;
            assert icon.right-icon.left==size && icon.bottom-icon.top==size;
            assert icon.centerX()==60 && icon.centerY()==80;
            assert sendRect.width()==(locked ? 54 : 24) : "recording accessibility target";
        }
    }
    void sample(float appear) {
        int x=0, y=0, resId=R.drawable.maw_send_logo;
        float openProgress=0, priceProgress=0;
        boolean inactive=false;
        Canvas canvas=new Canvas();
        Drawable drawable=new Drawable();
""" + appear + """
        assert canvas.x==0 && canvas.y==0 : "mark translated at t=" + appear;
        assert Math.sqrt(2)*11*canvas.scale <= 22 : "logo outside 44dp circle at t=" + appear;
    }
    public static void main(String[] args) {
        SendMotion test = new SendMotion();
        if (args[0].equals("geometry")) { test.checkGeometry(); return; }
        for (int i=0; i<=100; i++) {
            float t=i/100f;
            if (args[0].equals("appearance")) {
                test.sample(t);
            } else {
                Drawable send=new Drawable(), mic=new Drawable();
                test.drawIconInternal(new Canvas(), send, mic, t, 255);
                assert send.opacity==(int)(255*t) && mic.opacity==(int)(255*(1-t)) :
                    "record-to-send crossfade jumps at t=" + t;
            }
        }
    }
}
"""
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "SendMotion.java"
            path.write_text(source)
            subprocess.run(["javac", str(path)], check=True)
            for mode in ("geometry", "appearance", "crossfade"):
                with self.subTest(mode=mode):
                    subprocess.run(["java", "-ea", "-cp", folder, "SendMotion", mode], check=True)


if __name__ == "__main__":
    unittest.main()
