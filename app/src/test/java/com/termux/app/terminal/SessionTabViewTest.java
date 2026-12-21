package com.termux.app.terminal;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE, qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SessionTabViewTest {
    @Test public void openingTracksSelectionAndScrollWithoutTintingTheWallpaper() {
        Context context = RuntimeEnvironment.getApplication();
        SessionTabBar bar = new SessionTabBar(context, null);
        SessionTabScrollView scroll = new SessionTabScrollView(context, null);
        scroll.setHorizontalScrollBarEnabled(false);
        bar.addView(scroll, 300, 30);
        LinearLayout strip = new LinearLayout(context);
        scroll.addView(strip);
        View first = new SessionTabView(context, null);
        View second = new SessionTabView(context, null);
        strip.addView(first, 180, 30);
        strip.addView(second, 180, 30);
        int terminal = 0xff101216, surface = 0xff181a24, wallpaper = 0xff503c44;
        bar.select(scroll, first, surface, terminal);
        int exact = View.MeasureSpec.EXACTLY;
        bar.measure(View.MeasureSpec.makeMeasureSpec(360, exact), View.MeasureSpec.makeMeasureSpec(30, exact));
        bar.layout(0, 0, 360, 30);
        Bitmap pixels = Bitmap.createBitmap(360, 30, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(pixels);
        bar.draw(canvas);
        assertEquals(terminal, pixels.getPixel(90, 0));
        assertEquals(surface, pixels.getPixel(170, 0));
        for (int y = 0; y < 30; y++) {
            assertEquals(terminal, pixels.getPixel(0, y));
        }
        assertEquals(terminal, pixels.getPixel(90, 8));
        assertEquals(terminal, pixels.getPixel(90, 29));
        assertEquals(surface, pixels.getPixel(200, 20));

        bar.select(scroll, second, 0x69181a24, 0);
        bar.measure(View.MeasureSpec.makeMeasureSpec(360, exact), View.MeasureSpec.makeMeasureSpec(30, exact));
        bar.layout(0, 0, 360, 30);
        scroll.scrollTo(60, 0);
        pixels.eraseColor(wallpaper);
        bar.draw(canvas);
        assertNotEquals(wallpaper, pixels.getPixel(90, 20));
        assertNotEquals(wallpaper, pixels.getPixel(130, 0));
        assertEquals(wallpaper, pixels.getPixel(150, 20));
        assertEquals(wallpaper, pixels.getPixel(210, 0));
        assertEquals(wallpaper, pixels.getPixel(210, 29));
        assertEquals(pixels.getPixel(90, 20), pixels.getPixel(305, 20));
    }
}
