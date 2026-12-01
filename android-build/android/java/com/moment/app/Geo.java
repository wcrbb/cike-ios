package com.moment.app;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * 高德 Web 服务「逆地理编码」：把坐标换成具体地点名字。
 * 只显示名字，界面上绝不出现经纬度、精度、±米。坐标底层照存，用于地图跳转与日后换服务。
 *
 * Key 不写日志、不进备份包；出错时一律降级为「已记录位置 · 点一下命名」，不阻塞发布。
 */
public final class Geo {

    private static final String ENDPOINT = "https://restapi.amap.com/v3/geocode/regeo";
    private static final double PI = 3.1415926535897932384626;
    private static final double A = 6378245.0;
    private static final double EE = 0.00669342162296594323;

    public interface Callback { void done(String place); }

    /** 异步解析；回调一定在主线程，且 place 可能为 null（表示没解析出来）。 */
    public static void place(final double lat, final double lon, final String key,
                             final Callback cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        if (key == null || key.trim().isEmpty()) {
            h.post(new Runnable() { @Override public void run() { cb.done(null); } });
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                String r = null;
                try { r = request(lat, lon, key); } catch (Exception ignored) {}
                final String out = r;
                h.post(new Runnable() {
                    @Override public void run() { cb.done(out); }
                });
            }
        }, "moment-geo").start();
    }

    /** 设置页「测试连接」：不校验坐标，只用天安门附近的固定点探一次 Key 是否可用。 */
    public static void testKey(final String key, final Callback cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        if (key == null || key.trim().isEmpty()) {
            h.post(new Runnable() { @Override public void run() { cb.done(null); } });
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                String r = null;
                try { r = requestRaw(39.9087, 116.3975, key); } catch (Exception ignored) {}
                final String out = r;
                h.post(new Runnable() {
                    @Override public void run() {
                        if (out == null) cb.done(null);
                        else if (out.startsWith("ERR:")) cb.done(out);
                        else cb.done("OK");
                    }
                });
            }
        }, "moment-geo-test").start();
    }

    private static String request(double lat, double lon, String key) throws Exception {
        String raw = requestRaw(lat, lon, key);
        if (raw == null || raw.startsWith("ERR:")) return null;
        return parsePlace(raw);
    }

    private static String requestRaw(double lat, double lon, String key) throws Exception {
        double[] g = wgs84ToGcj02(lat, lon);
        // 高德 location 参数是「经度,纬度」，且要 GCJ-02 坐标
        String loc = String.format(java.util.Locale.US, "%.6f,%.6f", g[1], g[0]);
        String url = ENDPOINT + "?location=" + URLEncoder.encode(loc, "UTF-8")
                + "&key=" + URLEncoder.encode(key.trim(), "UTF-8")
                // all 才会返回 pois / aois（村庄、小区、店铺），base 只能退到乡镇一级
                + "&extensions=all&radius=1000&output=json";
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestMethod("GET");
        c.setRequestProperty("Accept", "application/json");
        try {
            int code = c.getResponseCode();
            if (code != 200) return "ERR:HTTP " + code;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            String body = new String(bo.toByteArray(), "UTF-8");
            JSONObject o = new JSONObject(body);
            String status = o.optString("status", "0");
            if (!"1".equals(status)) {
                String info = o.optString("info", "Key 不可用");
                String code2 = o.optString("infocode", "");
                // 不把 Key 本身打出来
                return "ERR:" + friendly(info, code2);
            }
            return body;
        } finally {
            c.disconnect();
        }
    }

    private static String friendly(String info, String code) {
        if ("10001".equals(code) || (info != null && info.contains("INVALID_USER_KEY")))
            return "Key 无效，检查有没有复制全";
        if ("10003".equals(code) || (info != null && info.contains("DAILY_QUERY_OVER_LIMIT")))
            return "今天免费额度用完了，明天再试";
        if ("10009".equals(code) || (info != null && info.contains("USERKEY_PLAT_NOMATCH")))
            return "Key 的平台类型不对，要选「Web服务」";
        if ("10005".equals(code)) return "这个 Key 没有逆地理编码权限";
        return info == null || info.isEmpty() ? "服务没返回结果" : info;
    }

    /** 挑最具体的地名：村庄/小区(AOI) → 最近的 POI → 街道门牌 → 地址细段 → 乡镇。 */
    private static String parsePlace(String body) {
        try {
            JSONObject root = new JSONObject(body);
            JSONObject r = root.optJSONObject("regeocode");
            if (r == null) return null;
            JSONObject ac = r.optJSONObject("addressComponent");
            String township = ac == null ? "" : clean(ac.optString("township", ""));
            String district = ac == null ? "" : clean(ac.optString("district", ""));

            // 1) AOI：村庄 / 小区 / 园区 / 学校，最像「具体地名」
            String aoi = nearest(r.optJSONArray("aois"), 1500);
            if (!aoi.isEmpty()) return withArea(aoi, township);

            // 2) 最近的 POI（村委会、店铺、景点…）；超过 500 米不拿来冒充当前位置
            String poi = nearest(r.optJSONArray("pois"), 500);
            if (!poi.isEmpty()) return withArea(poi, township);

            // 3) 街道 + 门牌号
            if (ac != null) {
                String street = joinStreet(ac);
                if (!street.isEmpty()) return withArea(street, township);
            }

            // 4) 完整地址里截出「镇/乡之后」的细段，通常含村名、组名、门牌
            String formatted = clean(r.optString("formatted_address", ""));
            if (!formatted.isEmpty()) {
                String fine = shorten(formatted);
                if (!fine.isEmpty()) return fine;
            }

            // 5) 实在没有更细的，才退到乡镇 / 区
            if (!township.isEmpty()) return township;
            if (!district.isEmpty()) return district;
        } catch (Exception ignored) {}
        return null;
    }

    /** 取数组里 distance 最小的一项的名字；超过 maxDist 米就认为不够具体。 */
    private static String nearest(JSONArray arr, int maxDist) {
        if (arr == null || arr.length() == 0) return "";
        String best = "";
        double bestD = Double.MAX_VALUE;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject p = arr.optJSONObject(i);
            if (p == null) continue;
            String n = clean(p.optString("name", ""));
            if (n.isEmpty()) continue;
            double dist;
            try { dist = Double.parseDouble(p.optString("distance", "99999")); }
            catch (Exception e) { dist = 99999; }
            if (dist < bestD) { bestD = dist; best = n; }
        }
        if (best.isEmpty() || bestD > maxDist) return "";
        return best;
    }

    /** POI 名太通用时补上乡镇，避免只显示「便利店」「公共厕所」。 */
    private static String withArea(String name, String township) {
        if (township.isEmpty() || name.contains(township)) return name;
        return township + " · " + name;
    }

    private static String joinStreet(JSONObject ac) {
        try {
            Object raw = ac.opt("streetNumber");
            String num = "", street = "";
            if (raw instanceof JSONObject) {
                JSONObject sn = (JSONObject) raw;
                num = clean(sn.optString("number", ""));
                street = clean(sn.optString("street", ""));
            }
            if (street.isEmpty()) return "";
            if (num.isEmpty()) return street;
            return street + num;
        } catch (Exception e) { return ""; }
    }

    private static String shorten(String s) {
        // 先截出「镇 / 乡 / 街道」之后的细段：村名、组名、门牌，别停在镇上
        String[] cuts = {"镇", "乡", "街道"};
        for (String c : cuts) {
            int i = s.indexOf(c);
            if (i > 0 && i < 16) {
                String rest = s.substring(i + c.length());
                if (rest.length() >= 2) {
                    return rest.length() > 26 ? rest.substring(0, 26) : rest;
                }
            }
        }
        int j = s.indexOf("区");
        if (j > 0 && j < 8 && j + 1 < s.length()) return s.substring(j + 1);
        int k = s.indexOf("市");
        if (k > 0 && k < 8 && k + 1 < s.length()) return s.substring(k + 1);
        return s.length() > 26 ? s.substring(0, 26) : s;
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.trim().replace("[]", "").replace("\"", "");
    }

    // ---------- WGS-84 → GCJ-02（国内地图统一偏移） ----------

    public static double[] wgs84ToGcj02(double lat, double lon) {
        if (outOfChina(lat, lon)) return new double[]{lat, lon};
        double dLat = transformLat(lon - 105.0, lat - 35.0);
        double dLon = transformLon(lon - 105.0, lat - 35.0);
        double radLat = lat / 180.0 * PI;
        double magic = Math.sin(radLat);
        magic = 1 - EE * magic * magic;
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI);
        dLon = (dLon * 180.0) / (A / sqrtMagic * Math.cos(radLat) * PI);
        return new double[]{lat + dLat, lon + dLon};
    }

    private static boolean outOfChina(double lat, double lon) {
        return lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271;
    }

    private static double transformLat(double x, double y) {
        double ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y
                + 0.2 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(y * PI) + 40.0 * Math.sin(y / 3.0 * PI)) * 2.0 / 3.0;
        ret += (160.0 * Math.sin(y / 12.0 * PI) + 320 * Math.sin(y * PI / 30.0)) * 2.0 / 3.0;
        return ret;
    }

    private static double transformLon(double x, double y) {
        double ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y
                + 0.1 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(x * PI) + 40.0 * Math.sin(x / 3.0 * PI)) * 2.0 / 3.0;
        ret += (150.0 * Math.sin(x / 12.0 * PI) + 300.0 * Math.sin(x / 30.0 * PI)) * 2.0 / 3.0;
        return ret;
    }

    private Geo() {}
}
