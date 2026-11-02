package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The satellite map's borders as vector lines (assets/satellite/borders.bin, made on the PC from GeoJSON and
 * simplified to about 400 m): the neighbours from Natural Earth's India view, India's states, and India's outline
 * from the Survey of India. Drawn for the area on screen, so they stay sharp at every zoom.
 */
final class Borders {

    /** Lines per layer: neighbours, states, India. Each line is lon, lat pairs quantised to 0..65535 over MapArea's limits. */
    private final List<List<char[]>> layers = new ArrayList<>();
    /** Each line's bounding box in the same units: minX, minY, maxX, maxY. */
    private final List<List<char[]>> boxes = new ArrayList<>();
    private static Borders loaded;

    private Borders() {
    }

    /** Read once per process; null when the asset cannot be read. */
    static synchronized Borders load(Context context) {
        if (loaded != null) return loaded;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                context.getAssets().open("satellite/borders.bin"), 65536))) {
            Borders b = new Borders();
            int layerCount = in.readInt();
            for (int l = 0; l < layerCount; l++) {
                int lines = in.readInt();
                List<char[]> layer = new ArrayList<>(lines), box = new ArrayList<>(lines);
                for (int i = 0; i < lines; i++) {
                    int n = in.readInt();
                    char[] pts = new char[n * 2];
                    char minX = Character.MAX_VALUE, minY = Character.MAX_VALUE, maxX = 0, maxY = 0;
                    for (int k = 0; k < n * 2; k += 2) {
                        pts[k] = in.readChar();
                        pts[k + 1] = in.readChar();
                        minX = (char) Math.min(minX, pts[k]);
                        maxX = (char) Math.max(maxX, pts[k]);
                        minY = (char) Math.min(minY, pts[k + 1]);
                        maxY = (char) Math.max(maxY, pts[k + 1]);
                    }
                    layer.add(pts);
                    box.add(new char[]{minX, minY, maxX, maxY});
                }
                b.layers.add(layer);
                b.boxes.add(box);
            }
            loaded = b;
            return b;
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /** Draws the lines that fall in the area: neighbours, then states, then India's outline on top. */
    void draw(Canvas c, MapArea area, int width, int height, float d) {
        // Thicker as the map zooms in, as a web map draws them.
        float grow = 1f + 0.15f * area.zoom;
        Paint[] paints = {
                stroke(1.1f * d * grow, 0xA6FFFFFF),
                stroke(0.8f * d * grow, 0x80FFFFFF),
                stroke(1.6f * d * grow, 0xF2FFFFFF)};
        paints[2].setShadowLayer(2.5f * d, 0, 0, 0x99000000);
        double qx = 65535 / (MapArea.LIMIT_LON1 - MapArea.LIMIT_LON0), qy = 65535 / (MapArea.LIMIT_LAT1 - MapArea.LIMIT_LAT0);
        // The area in the file's units, and the scale from those units to screen pixels.
        double ax0 = (area.lon0 - MapArea.LIMIT_LON0) * qx, ax1 = (area.lon1 - MapArea.LIMIT_LON0) * qx;
        double ay0 = (MapArea.LIMIT_LAT1 - area.lat1) * qy, ay1 = (MapArea.LIMIT_LAT1 - area.lat0) * qy;
        float sx = (float) (width / (ax1 - ax0)), sy = (float) (height / (ay1 - ay0));
        Path path = new Path();
        for (int l = 0; l < layers.size() && l < paints.length; l++) {
            path.rewind();
            List<char[]> layer = layers.get(l), box = boxes.get(l);
            for (int i = 0; i < layer.size(); i++) {
                char[] b = box.get(i);
                if (b[2] < ax0 || b[0] > ax1 || b[3] < ay0 || b[1] > ay1) continue;
                char[] pts = layer.get(i);
                float lastX = (float) ((pts[0] - ax0) * sx), lastY = (float) ((pts[1] - ay0) * sy);
                path.moveTo(lastX, lastY);
                for (int k = 2; k < pts.length; k += 2) {
                    float x = (float) ((pts[k] - ax0) * sx), y = (float) ((pts[k + 1] - ay0) * sy);
                    // Points closer than a pixel add nothing but drawing time.
                    if (k < pts.length - 2 && Math.abs(x - lastX) < 1.2f && Math.abs(y - lastY) < 1.2f) continue;
                    path.lineTo(x, y);
                    lastX = x;
                    lastY = y;
                }
            }
            c.drawPath(path, paints[l]);
        }
    }

    private static Paint stroke(float width, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(color);
        return p;
    }
}
