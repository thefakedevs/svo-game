package dev.svolobby;

import java.util.List;

// The renderer rotates these local coordinates around the bottom centre of the display.
// The back sits flush on the block grid. The one visible face has a 2:1 aspect.
public final class ScreenShape {
 private ScreenShape(){}
 public static final int LEFT=-4, RIGHT=4, BOTTOM=3, TOP=7, BACK=4;
 static final int DEFAULT_WIDTH = RIGHT - LEFT;
 static final List<Integer> WIDTHS = List.of(4, 5, DEFAULT_WIDTH);
 static float scale(int width) { return (float)width / DEFAULT_WIDTH; }
 // The selected block is the middle one for odd widths and the left of the two middle ones otherwise.
 static float offset(int width) { return width % 2 == 0 ? .5f : 0f; }
 static String dimensions(int width) { return width + "×" + width / 2 + (width % 2 == 0 ? "" : ",5"); }
 public static final float FRONT=BACK+2/16f;
 public static final float U0=LEFT+1/16f, U1=RIGHT-1/16f;
 public static final float V0=BOTTOM+1/32f, V1=TOP-1/32f;
 public static final float WIDTH=U1-U0, HEIGHT=V1-V0;
}
