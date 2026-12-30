package dev.svolobby;

/** One framebuffer transform for the menu, animated photos and input. Only the visible panel
 * gets a texture. One texel is one screen pixel, including with odd sizes and fractional offsets. */
record PanelLayout(int frameWidth, int frameHeight, double scale, int left, int top, int width, int height) {
    static PanelLayout fit(int fw, int fh, int kind, int teams) {
        fw = Math.max(1, fw);
        fh = Math.max(1, fh);
        double available = Math.min(fw, fh * (16.0 / 9));
        boolean vote = kind == Menu.VOTE;
        double scale = available / 1920 * Math.clamp(1280.0 / available, 1, vote ? 1.065 : 1.135);
        int span = vote ? Menu.SPAN : (Menu.TEAM_CARD + Menu.GAP) * teams - Menu.GAP;
        int left = (int)Math.floor((fw - span * scale) / 2);
        int top = (int)Math.floor(fh * .5 + ((vote ? Menu.VY : Menu.TY) - 540) * scale);
        int bottom = (int)Math.ceil(fh * .5 + ((vote ? Menu.FOOT + 78 : Menu.TAIL + 80) - 540) * scale);
        return new PanelLayout(fw, fh, scale, left, top, fw - 2*left, bottom - top);
    }

    double originX() { return frameWidth * .5 - 960 * scale; }
    double originY() { return frameHeight * .5 - 540 * scale; }
    int inputX(double x, int guiWidth) {
        return (int)Math.floor((x * frameWidth / guiWidth - originX()) / scale);
    }
    int inputY(double y, int guiHeight) {
        return (int)Math.floor((y * frameHeight / guiHeight - originY()) / scale);
    }
}
