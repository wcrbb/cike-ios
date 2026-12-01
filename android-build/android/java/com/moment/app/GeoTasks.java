package com.moment.app;

import android.content.Context;

import java.util.List;

/**
 * 有坐标、没地名的记录自动补地名：
 * 拿到高德 Key / 连上网 / 同步完成后都会重试一次，不用重发记录。
 * Key 不写日志，失败就保持「已记录位置 · 点一下命名」。
 */
public final class GeoTasks {

    private static volatile long lastTry = 0;

    public static void retry(Context c) {
        if (System.currentTimeMillis() - lastTry < 60_000) return;
        lastTry = System.currentTimeMillis();
        final Context app = c.getApplicationContext();
        final Prefs prefs = new Prefs(app);
        if (!prefs.hasAmapKey()) return;
        final Db db = new Db(app);
        final List<Models.Entry> todo = db.needGeocode();
        db.close();
        if (todo.isEmpty()) return;
        for (final Models.Entry e : todo) {
            Geo.place(e.lat, e.lon, prefs.amapKey(), new Geo.Callback() {
                @Override public void done(String place) {
                    if (place == null || place.trim().isEmpty()) return;
                    Db d = new Db(app);
                    d.setAddress(e.id, place.trim());
                    d.close();
                }
            });
        }
    }

    public static void forceRetry(Context c) {
        lastTry = 0;
        retry(c);
    }

    private GeoTasks() {}
}
