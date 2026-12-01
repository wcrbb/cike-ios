package com.moment.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * 只在用户主动点「添加位置」时取一次坐标，绝不后台跟踪。
 * v2 修复：
 *  - 先查系统「位置信息」总开关（华为/部分 ROM 关闭它时，权限给了也拿不到位置）；
 *  - FINE 与 COARSE 都接受；
 *  - GPS / NETWORK / PASSIVE 并发请求，谁先来用谁，并持续挑更准的；
 *  - 18 秒超时；超时时只要有任意缓存位置就用缓存，不再直接失败；
 *  - 平板无 GPS 硬件时也能靠网络定位出结果。
 */
public final class Loc {

    public static final int FAIL_NO_PERMISSION = 1;
    public static final int FAIL_SYSTEM_OFF = 2;
    public static final int FAIL_NO_PROVIDER = 3;
    public static final int FAIL_TIMEOUT = 4;

    public interface Callback {
        void done(double lat, double lon, float accuracy);
        void fail(int reason);
    }

    public static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 系统级「位置信息」总开关。API 28+ 用 LocationManager；以下回退 Settings.Secure。 */
    public static boolean systemLocationOn(Context c) {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return false;
        if (android.os.Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
        try {
            int mode = Settings.Secure.getInt(c.getContentResolver(),
                    Settings.Secure.LOCATION_MODE);
            return mode != Settings.Secure.LOCATION_MODE_OFF;
        } catch (Exception e) {
            return false;
        }
    }

    public static String failText(int reason) {
        switch (reason) {
            case FAIL_NO_PERMISSION: return "没有定位权限，可在系统设置里打开";
            case FAIL_SYSTEM_OFF: return "系统的「位置信息」总开关没打开，去下拉栏或设置里开一下";
            case FAIL_NO_PROVIDER: return "这台设备当前没有可用的定位方式";
            default: return "暂时拿不到位置，可以先照常发布";
        }
    }

    public static void once(final Context c, final Callback cb) {
        if (!permitted(c)) { cb.fail(FAIL_NO_PERMISSION); return; }
        if (!systemLocationOn(c)) { cb.fail(FAIL_SYSTEM_OFF); return; }

        final LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) { cb.fail(FAIL_NO_PROVIDER); return; }

        Location cached = null;
        try {
            List<String> providers = lm.getProviders(true);
            for (String p : providers) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (cached == null || better(l, cached))) cached = l;
            }
        } catch (SecurityException e) {
            cb.fail(FAIL_NO_PERMISSION);
            return;
        }

        // 10 分钟内的新鲜缓存直接用，快且省电
        if (cached != null && System.currentTimeMillis() - cached.getTime() < 10 * 60 * 1000L
                && cached.getAccuracy() > 0 && cached.getAccuracy() <= 100f) {
            cb.done(cached.getLatitude(), cached.getLongitude(), cached.getAccuracy());
            return;
        }

        final Location[] best = {cached};
        final Handler h = new Handler(Looper.getMainLooper());
        final boolean[] fired = {false};
        final ArrayList<LocationListener> listeners = new ArrayList<>();

        final Runnable finish = new Runnable() {
            @Override public void run() {
                if (fired[0]) return;
                fired[0] = true;
                for (LocationListener l : listeners) {
                    try { lm.removeUpdates(l); } catch (Exception ignored) {}
                }
                Location b = best[0];
                if (b != null) cb.done(b.getLatitude(), b.getLongitude(), b.getAccuracy());
                else cb.fail(FAIL_TIMEOUT);
            }
        };
        final Runnable timeout = new Runnable() {
            @Override public void run() { finish.run(); }
        };

        List<String> enabled;
        try { enabled = lm.getProviders(true); }
        catch (Exception e) { cb.fail(FAIL_NO_PROVIDER); return; }

        final String[] want = {
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
        };
        int started = 0;
        for (final String provider : want) {
            if (!enabled.contains(provider)) continue;
            if (LocationManager.PASSIVE_PROVIDER.equals(provider) && started > 0) continue;
            LocationListener li = new LocationListener() {
                @Override public void onLocationChanged(Location l) {
                    if (fired[0] || l == null) return;
                    if (best[0] == null || better(l, best[0])) best[0] = l;
                    // 拿到足够准的位置就立刻收；否则等更准的或等超时
                    if (l.getAccuracy() > 0 && l.getAccuracy() <= 40f) {
                        h.removeCallbacks(timeout);
                        finish.run();
                    }
                }
                @Override public void onStatusChanged(String p, int s, Bundle e) {}
                @Override public void onProviderEnabled(String p) {}
                @Override public void onProviderDisabled(String p) {}
            };
            listeners.add(li);
            try {
                lm.requestLocationUpdates(provider, 0, 0, li, Looper.getMainLooper());
                started++;
            } catch (Exception ignored) {
                listeners.remove(li);
            }
        }
        if (started == 0) {
            if (best[0] != null) {
                cb.done(best[0].getLatitude(), best[0].getLongitude(), best[0].getAccuracy());
            } else cb.fail(FAIL_NO_PROVIDER);
            return;
        }
        h.postDelayed(timeout, 18_000);
    }

    private static boolean better(Location a, Location b) {
        // 先看新鲜度差距（差 2 分钟以上优先新的），再看精度
        if (Math.abs(a.getTime() - b.getTime()) > 2 * 60 * 1000L) {
            return a.getTime() > b.getTime();
        }
        float aa = a.getAccuracy() > 0 ? a.getAccuracy() : Float.MAX_VALUE;
        float bb = b.getAccuracy() > 0 ? b.getAccuracy() : Float.MAX_VALUE;
        return aa < bb;
    }

    private Loc() {}
}
