package com.moment.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 同一 WiFi 下的加密同步引擎（平台无关协议，将来 iOS 端可照此对接）。
 *
 * 发现：UDP 广播只带设备身份，不带任何记录内容；也支持手动填 IP。
 * 传输：TCP；握手明文交换长期公钥 + 每次会话临时 ECDH 公钥（前向保密），
 *       之后每一帧都用 AES-256-GCM，aad 绑定严格递增的序号防重放。
 * 配对：主手机给 6 位配对码，双方各自算出 SAS 核对码，肉眼一致才确认入群。
 * 内容：私密记录根本不进同步载荷；授权记录按成员公钥单独加密；
 *       离线目标的内容封成解不开的密文信封，由在线设备暂存转发。
 */
public final class Sync {

    public static final int UDP_PORT = 47831;
    public static final int TCP_PORT = 47832;
    private static final int DISCOVER_MS = 5000;
    private static final int CHUNK = 192 * 1024;

    private static final Sync I = new Sync();
    public static Sync get() { return I; }

    private Context app;
    private boolean started;
    private volatile boolean running;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Peer> peers = new HashMap<>();
    private ServerSocket server;
    private DatagramSocket udp;
    private WifiManager.MulticastLock multicast;
    private Thread udpThread, beaconThread, serverThread;
    private volatile long lastRound = 0;
    private volatile boolean syncing = false;

    /** 配对等待：主手机点「添加设备」后有效 3 分钟。 */
    private volatile String pairCode = null;
    private volatile long pairUntil = 0;
    private volatile PendingPair pending;
    private volatile String lastSas = "";
    private volatile String pairingHint = "";

    public static final class Peer {
        public String id;
        public String name;
        public String group;
        public long epoch;
        public boolean paired;
        public boolean pairing;
        public String ip;
        public int port = TCP_PORT;
        public long seenAt;
    }

    private static final class PendingPair {
        String id, name, model, longPub;
        CountDownLatch latch = new CountDownLatch(1);
        volatile boolean approved;
        volatile String role = Models.ROLE_SELF;
        volatile String guestPerm = Models.GUEST_SELECTED;
    }

    public interface Listener { void changed(String state); }
    private volatile Listener listener;
    /** 页面用的状态监听可以有多个，互不覆盖；通知栏那一个仍走 listener()。 */
    private final java.util.concurrent.CopyOnWriteArrayList<Listener> pageListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    public void listener(Listener l) { listener = l; }
    public void addPageListener(Listener l) {
        if (l != null && !pageListeners.contains(l)) pageListeners.add(l);
    }
    public void removePageListener(Listener l) { if (l != null) pageListeners.remove(l); }

    // ---------- 生命周期 ----------

    public synchronized void start(Context c) {
        if (started) return;
        app = c.getApplicationContext();
        started = true;
        running = true;
        ensureSelfInRoster();
        startServer();
        startUdp();
    }

    public void stop() {
        running = false;
        started = false;
        try { if (udp != null) udp.close(); } catch (Exception ignored) {}
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        try { if (multicast != null && multicast.isHeld()) multicast.release(); } catch (Exception ignored) {}
    }

    /** 本机永远在名册里；是否管理员由用户手动指定，绝不按安装先后自动定。 */
    private void ensureSelfInRoster() {
        try {
            Db db = new Db(app);
            String id = new Prefs(app).deviceId();
            Models.Device d = db.device(id);
            if (d == null) {
                d = new Models.Device();
                d.id = id;
                d.joinedAt = System.currentTimeMillis();
                d.pubKey = Crypto.encodeKey(Crypto.identity(app).getPublic());
                d.fingerprint = Crypto.fingerprint(Crypto.identity(app).getPublic());
                d.status = Models.DEV_ACTIVE;
                d.isAdmin = 0;
            }
            d.name = new Prefs(app).deviceName();
            d.avatar = new Prefs(app).avatar();   // 头像也进名册，改名/换图后对方刷新即更新
            d.profileRev = new Prefs(app).profileRev();
            d.model = android.os.Build.MODEL;
            d.lastSeen = System.currentTimeMillis();
            db.putDevice(d);
            db.close();
        } catch (Exception ignored) {}
    }

    public boolean onWifi(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo n = cm.getActiveNetworkInfo();
            return n != null && n.isConnected() && n.getType() == ConnectivityManager.TYPE_WIFI;
        } catch (Exception e) { return false; }
    }

    // ---------- 广播发现（帧里绝不含记录内容） ----------

    private void startUdp() {
        try {
            WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            if (wm != null && (multicast == null || !multicast.isHeld())) {
                multicast = wm.createMulticastLock("moment-sync");
                multicast.setReferenceCounted(true);
                multicast.acquire();
            }
        } catch (Exception ignored) {}

        // 华为 EMUI 息屏 / 后台冻结后会让 socket 失效、多播锁被回收。
        // 旧实现里 udp.receive() 一抛异常整个线程就永久退出，只能「杀后台重进」才能再发现设备
        // —— 这正是真机上「退出重进才同步」的根因。现在外层常驻，内层坏了延时重建。
        if (udpThread == null || !udpThread.isAlive()) {
            udpThread = new Thread(new Runnable() {
                @Override public void run() {
                    byte[] buf = new byte[2048];
                    while (running) {
                        DatagramSocket s = null;
                        try {
                            s = new DatagramSocket(null);
                            s.setReuseAddress(true);
                            s.setBroadcast(true);
                            s.bind(new InetSocketAddress(UDP_PORT));
                            udp = s;
                            while (running) {
                                DatagramPacket p = new DatagramPacket(buf, buf.length);
                                s.receive(p);
                                String t = new String(p.getData(), p.getOffset(),
                                        p.getLength(), "UTF-8");
                                handleBeacon(t, p.getAddress().getHostAddress());
                            }
                        } catch (Exception e) {
                            if (running) Log.w("moment-sync", "udp 接收中断，准备重建", e);
                        } finally {
                            try { if (s != null) s.close(); } catch (Exception ignored) {}
                            if (udp == s) udp = null;
                        }
                        if (running) {
                            beacon();   // 重建期间主动喊一声，让对方尽快重新发现我
                            try { Thread.sleep(1200); } catch (InterruptedException e) { return; }
                        }
                    }
                }
            }, "moment-udp");
            udpThread.setDaemon(true);
            udpThread.start();
        }

        if (beaconThread == null || !beaconThread.isAlive()) {
            beaconThread = new Thread(new Runnable() {
                @Override public void run() {
                    while (running) {
                        beacon();
                        try { Thread.sleep(DISCOVER_MS); } catch (InterruptedException e) { return; }
                    }
                }
            }, "moment-beacon");
            beaconThread.setDaemon(true);
            beaconThread.start();
        }
    }

    /** 后台被冻结/唤醒后，把死掉的线程、socket、多播锁全部重建，不用重启 App。 */
    private synchronized void ensureAlive() {
        if (app == null || !running) return;
        try {
            WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            if (wm != null && (multicast == null || !multicast.isHeld())) {
                multicast = wm.createMulticastLock("moment-sync");
                multicast.setReferenceCounted(true);
                multicast.acquire();
            }
        } catch (Exception ignored) {}
        if (udpThread == null || !udpThread.isAlive() || udp == null || udp.isClosed()
                || beaconThread == null || !beaconThread.isAlive()) startUdp();
        if (serverThread == null || !serverThread.isAlive()
                || server == null || server.isClosed()) startServer();
    }

    private void beacon() {
        try {
            Prefs p = new Prefs(app);
            JSONObject o = new JSONObject();
            o.put("t", "discover");
            o.put("id", p.deviceId());
            o.put("name", p.deviceName());
            o.put("group", p.groupId());
            o.put("epoch", p.epoch());
            o.put("paired", p.paired() || p.isAdmin());
            o.put("admin", p.adminId());
            o.put("pairing", pairCode != null && System.currentTimeMillis() < pairUntil);
            o.put("port", TCP_PORT);
            byte[] b = o.toString().getBytes("UTF-8");
            DatagramSocket s = new DatagramSocket();
            s.setBroadcast(true);
            DatagramPacket dp = new DatagramPacket(b, b.length,
                    InetAddress.getByName("255.255.255.255"), UDP_PORT);
            s.send(dp);
            s.close();
        } catch (Exception ignored) {}
    }

    private void handleBeacon(String s, String ip) {
        try {
            JSONObject o = new JSONObject(s);
            if (!"discover".equals(o.optString("t"))) return;
            String id = o.optString("id", "");
            if (id.isEmpty() || id.equals(new Prefs(app).deviceId())) return;
            synchronized (peers) {
                Peer p = peers.get(id);
                if (p == null) { p = new Peer(); peers.put(id, p); }
                p.id = id;
                p.ip = ip;
                p.name = o.optString("name", "设备");
                p.group = o.optString("group", "");
                p.epoch = o.optLong("epoch", 1);
                p.paired = o.optBoolean("paired", false);
                p.pairing = o.optBoolean("pairing", false);
                p.port = o.optInt("port", TCP_PORT);
                p.seenAt = System.currentTimeMillis();
            }
            Prefs pf = new Prefs(app);
            if (!pf.groupId().isEmpty() && pf.groupId().equals(o.optString("group", ""))) {
                pf.rememberPeerIp(id, ip);
            }
        } catch (Exception ignored) {}
    }

    public List<Peer> discovered() {
        ArrayList<Peer> out = new ArrayList<>();
        long cut = System.currentTimeMillis() - 20_000;
        synchronized (peers) {
            for (Peer p : peers.values()) if (p.seenAt >= cut) out.add(p);
        }
        return out;
    }

    /** 主手机上「可以加入的设备」：还没配对、或群不同的。 */
    public List<Peer> joinable() {
        ArrayList<Peer> out = new ArrayList<>();
        String myGroup = new Prefs(app).groupId();
        for (Peer p : discovered()) {
            if (!p.paired || !myGroup.equals(p.group)) out.add(p);
        }
        return out;
    }

    // ---------- 服务端 ----------

    private void startServer() {
        if (serverThread != null && serverThread.isAlive()) return;
        serverThread = new Thread(new Runnable() {
            @Override public void run() {
                while (running) {
                    ServerSocket ss = null;
                    try {
                        ss = new ServerSocket(TCP_PORT);
                        ss.setReuseAddress(true);
                        server = ss;
                        while (running) {
                            final Socket s = ss.accept();
                            s.setSoTimeout(120_000);
                            new Thread(new Runnable() {
                                @Override public void run() { serve(s); }
                            }, "moment-serve").start();
                        }
                    } catch (Exception e) {
                        if (running) Log.w("moment-sync", "监听中断，准备重建", e);
                    } finally {
                        try { if (ss != null) ss.close(); } catch (Exception ignored) {}
                        if (server == ss) server = null;
                    }
                    if (running) {
                        try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                    }
                }
            }
        }, "moment-server");
        serverThread.setDaemon(true);
        serverThread.start();
    }

    // ---------- 握手（明文只交换公钥，不交换内容） ----------

    private static final class Hello {
        String id, name, group, longPub, ephPub, salt, model, admin;
        long epoch;
        boolean paired;
        boolean bidir;
        String type;
        String code;
    }

    private Hello readHello(DataInputStream in) throws Exception {
        int len = in.readInt();
        if (len <= 0 || len > 64 * 1024) throw new Exception("bad hello");
        byte[] b = new byte[len];
        in.readFully(b);
        JSONObject o = new JSONObject(new String(b, "UTF-8"));
        Hello h = new Hello();
        h.type = o.optString("t", "hello");
        h.id = o.optString("id", "");
        h.name = o.optString("name", "设备");
        h.model = o.optString("model", "");
        h.group = o.optString("group", "");
        h.admin = o.optString("admin", "");
        h.longPub = o.optString("long", "");
        h.ephPub = o.optString("eph", "");
        h.salt = o.optString("salt", "");
        h.epoch = o.optLong("epoch", 1);
        h.paired = o.optBoolean("paired", false);
        h.bidir = o.optBoolean("bidir", false);
        h.code = o.optString("code", "");
        return h;
    }

    private void writeHello(DataOutputStream out, KeyPair eph, byte[] salt,
                            String type, String code) throws Exception {
        Prefs p = new Prefs(app);
        JSONObject o = new JSONObject();
        o.put("t", type);
        o.put("id", p.deviceId());
        o.put("name", p.deviceName());
        o.put("model", android.os.Build.MODEL);
        o.put("group", p.groupId());
        o.put("admin", p.adminId());
        o.put("epoch", p.epoch());
        o.put("paired", p.paired() || p.isAdmin());
        o.put("bidir", true);
        o.put("long", Crypto.encodeKey(Crypto.identity(app).getPublic()));
        o.put("eph", Crypto.encodeKey(eph.getPublic()));
        o.put("salt", Crypto.b64(salt));
        if (code != null) o.put("code", code);
        byte[] b = o.toString().getBytes("UTF-8");
        out.writeInt(b.length);
        out.write(b);
        out.flush();
    }

    private static byte[] derive(PrivateKeyHolder mine, String peerEph, String peerLong,
                                 byte[] saltA, byte[] saltB) {
        PublicKey eph = Crypto.publicKey(peerEph);
        if (eph == null) return null;
        byte[] shared = Crypto.sessionKey(mine.priv, eph, Crypto.concat(saltA, saltB),
                context(mine.longB64, peerLong));
        return shared;
    }

    /** context 绑定双方长期身份，顺序无关，防中间人替换公钥。 */
    private static String context(String a, String b) {
        byte[] x = a.getBytes(), y = b.getBytes();
        String first = Crypto.b64(Crypto.concat(x, y));
        String second = Crypto.b64(Crypto.concat(y, x));
        return first.compareTo(second) <= 0 ? first : second;
    }

    private static final class PrivateKeyHolder {
        java.security.PrivateKey priv;
        String longB64;
    }

    private PrivateKeyHolder myKeys(KeyPair eph) {
        PrivateKeyHolder k = new PrivateKeyHolder();
        k.priv = eph.getPrivate();
        k.longB64 = Crypto.encodeKey(Crypto.identity(app).getPublic());
        return k;
    }

    // ---------- 加密帧 ----------

    private static final class Wire {
        DataInputStream in;
        DataOutputStream out;
        byte[] key;
        long sendSeq = 0;   // 本端发出去的帧序号，严格递增
        long recvSeq = 0;   // 本端收到的帧序号，必须严格递增，否则判重放
        int sendDir = 1;    // 发起方→接收方 = 1；接收方→发起方 = 2
        int recvDir = 2;
        String peerId;

        void send(JSONObject o) throws Exception {
            byte[] plain = o.toString().getBytes("UTF-8");
            sendSeq++;
            byte[] aad = aad(sendDir, sendSeq);
            byte[] blob = Crypto.seal(key, plain, aad);
            out.writeInt(blob.length);
            out.write(blob);
            out.flush();
        }

        JSONObject recv() throws Exception {
            int len = in.readInt();
            if (len <= 0 || len > 8 * 1024 * 1024) throw new Exception("bad frame");
            byte[] blob = new byte[len];
            in.readFully(blob);
            recvSeq++;
            // aad 绑定「方向 + 本端应收到的第 N 帧」，复用旧序号的密文会解不开
            byte[] plain = Crypto.open(key, blob, aad(recvDir, recvSeq));
            if (plain == null) throw new Exception("decrypt failed / replay");
            return new JSONObject(new String(plain, "UTF-8"));
        }

        private byte[] aad(int dir, long n) {
            byte[] b = new byte[9];
            b[0] = (byte) dir;
            for (int i = 0; i < 8; i++) b[1 + i] = (byte) (n >>> (56 - 8 * i));
            return b;
        }
    }

    // ---------- 会话：服务端 ----------

    private void serve(Socket sock) {
        DataInputStream in = null;
        DataOutputStream out = null;
        try {
            in = new DataInputStream(sock.getInputStream());
            out = new DataOutputStream(sock.getOutputStream());
            Hello first = readHello(in);

            if ("pair".equals(first.type)) { doPairServer(in, out, first); return; }
            if (!"hello".equals(first.type)) return;

            Prefs prefs = new Prefs(app);
            Db db = new Db(app);
            Models.Device dev = db.device(first.id);

            if (dev == null) {
                plain(out, "deny", "这台设备还没加入，先在主手机上点「添加设备」");
                db.close();
                return;
            }
            if (Models.DEV_REMOVED.equals(dev.status)) {
                plain(out, "kicked", "你已被移出这个群");
                db.close();
                return;
            }
            if (!prefs.groupId().equals(first.group)) {
                plain(out, "deny", "不在同一个群");
                db.close();
                return;
            }
            db.touchDevice(first.id, System.currentTimeMillis());
            db.close();
            if (sock.getInetAddress() != null) {
                prefs.rememberPeerIp(first.id, sock.getInetAddress().getHostAddress());
            }

            KeyPair eph = Crypto.ephemeral();
            byte[] saltB = Crypto.nonce(16);
            writeHello(out, eph, saltB, "hello", null);

            byte[] saltA = Crypto.unb64(first.salt);
            if (saltA == null) return;
            PrivateKeyHolder mine = myKeys(eph);
            byte[] key = derive(mine, first.ephPub, first.longPub, saltA, saltB);
            if (key == null) return;

            lastSas = Crypto.sas(key, Crypto.unb64(first.ephPub),
                    eph.getPublic().getEncoded());

            Wire w = new Wire();
            w.in = in; w.out = out; w.key = key; w.peerId = first.id;
            w.sendDir = 2; w.recvDir = 1;
            JSONObject req = w.recv();
            if (!Models.MSG_PULL.equals(req.optString("t"))) return;
            Db wdb = new Db(app);
            long wm = watermark(wdb, first.id);
            wdb.close();
            pushTo(w, first.id, wm, req.optJSONArray("have"));
            JSONObject done = new JSONObject();
            done.put("t", Models.MSG_DONE);
            w.send(done);
            Db wdb2 = new Db(app);
            wdb2.setCfg("push_" + first.id, String.valueOf(wdb2.nextRev() - 1));
            wdb2.close();

            // v2.3 双向互推：同一条 TCP 连接顺手把对方的新记录与名册拉过来，不再出现单向不同步
            if (first.bidir && req.optBoolean("bidir", false)) {
                JSONObject revPull = new JSONObject();
                revPull.put("t", Models.MSG_PULL);
                revPull.put("since", 0L);
                revPull.put("have", haveMedia());
                w.send(revPull);

                boolean more = true;
                boolean dirtyAny = false;
                while (more) {
                    JSONObject f = w.recv();
                    String t = f.optString("t", "");
                    if (Models.MSG_PUSH.equals(t)) {
                        if (applyPush(f, first.id)) dirtyAny = true;
                        prefs.lastSyncAt(System.currentTimeMillis());
                    } else if (Models.MSG_MEDIA.equals(t)) {
                        applyMedia(f);
                        dirtyAny = true;
                    } else if (Models.MSG_DONE.equals(t)) {
                        more = false;
                    }
                }
                prefs.lastSyncAt(System.currentTimeMillis());
                if (dirtyAny) {
                    LiveBackup.trigger(app);
                    state("已收到新内容 · " + Fmt.time(prefs.lastSyncAt()));
                }
            }
        } catch (Exception e) {
            // 以前这里静默吞掉，大文件传崩了用户只看到「上次同步时间」不动，无从查起
            Log.w("moment-sync", "这一轮推送没发完", e);
        } finally {
            close(sock, in, out);
        }
    }

    private long watermark(Db db, String peerId) {
        try { return Long.parseLong(db.cfg("push_" + peerId, "0")); }
        catch (Exception e) { return 0; }
    }

    private void plain(DataOutputStream out, String type, String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", type);
            o.put("msg", msg);
            byte[] b = o.toString().getBytes("UTF-8");
            out.writeInt(b.length);
            out.write(b);
            out.flush();
        } catch (Exception ignored) {}
    }

    // ---------- 会话：客户端 ----------

    /** 对一台设备发起一次同步。auto=true 表示自动触发，不弹提示。 */
    public void syncWith(final String ip, final int port, final boolean manual) {
        if (app == null || ip == null || ip.isEmpty()) return;
        new Thread(new Runnable() {
            @Override public void run() { client(ip, port, manual); }
        }, "moment-client").start();
    }

    private void client(String ip, int port, boolean manual) {
        Socket sock = null;
        DataInputStream in = null;
        DataOutputStream out = null;
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress(ip, port), 6000);
            // 大视频分片要传几十秒，30 秒读超时会把一轮同步硬生生掐断
            sock.setSoTimeout(120_000);
            in = new DataInputStream(sock.getInputStream());
            out = new DataOutputStream(sock.getOutputStream());

            Prefs prefs = new Prefs(app);
            KeyPair eph = Crypto.ephemeral();
            byte[] saltA = Crypto.nonce(16);
            writeHello(out, eph, saltA, "hello", null);

            // 服务端回一个明文帧：可能是拒绝/被踢，也可能是它自己的 hello
            Hello second = readHello(in);
            if ("deny".equals(second.type)) {
                if (manual) state("对方还没把你加进群 · 在主手机上点「添加设备」");
                return;
            }
            if ("kicked".equals(second.type)) { onKicked(); return; }
            if (!"hello".equals(second.type)) return;
            prefs.rememberPeerIp(second.id, ip);

            byte[] saltB = Crypto.unb64(second.salt);
            if (saltB == null) return;
            PrivateKeyHolder mine = myKeys(eph);
            byte[] key = derive(mine, second.ephPub, second.longPub, saltA, saltB);
            if (key == null) return;

            lastSas = Crypto.sas(key, eph.getPublic().getEncoded(),
                    Crypto.unb64(second.ephPub));

            Wire w = new Wire();
            w.in = in; w.out = out; w.key = key; w.peerId = second.id;
            JSONObject pull = new JSONObject();
            pull.put("t", Models.MSG_PULL);
            pull.put("since", 0L);
            pull.put("bidir", true);
            pull.put("have", haveMedia());
            w.send(pull);

            boolean more = true;
            boolean dirtyAny = false;
            while (more) {
                JSONObject f = w.recv();
                String t = f.optString("t", "");
                if (Models.MSG_PUSH.equals(t)) {
                    boolean dirty = applyPush(f, second.id);
                    if (dirty) dirtyAny = true;
                    prefs.lastSyncAt(System.currentTimeMillis());
                    state(dirty ? "已收到新内容 · 正在传附件…" : "对齐中 · 正在传附件…");
                } else if (Models.MSG_MEDIA.equals(t)) {
                    applyMedia(f);
                    dirtyAny = true;
                } else if (Models.MSG_DONE.equals(t)) {
                    more = false;
                }
            }

            // v2.3 双向互推：紧接着把本机持有的新记录、全量设备明细、本子反向推给对方
            if (second.bidir) {
                JSONObject revReq = w.recv();
                if (Models.MSG_PULL.equals(revReq.optString("t"))) {
                    Db rdb = new Db(app);
                    long wm = watermark(rdb, second.id);
                    rdb.close();
                    pushTo(w, second.id, wm, revReq.optJSONArray("have"));
                    JSONObject rDone = new JSONObject();
                    rDone.put("t", Models.MSG_DONE);
                    w.send(rDone);
                    Db rdb2 = new Db(app);
                    rdb2.setCfg("push_" + second.id, String.valueOf(rdb2.nextRev() - 1));
                    rdb2.close();
                }
            }

            prefs.lastSyncAt(System.currentTimeMillis());
            Db d = new Db(app);
            long hi = d.nextRev() - 1;
            d.close();
            prefs.lastRevSent(hi);
            prefs.peerRev(second.id, hi);
            if (dirtyAny) LiveBackup.trigger(app);
            state(dirtyAny ? "已收到新内容 · " + Fmt.time(prefs.lastSyncAt())
                    : "已同步 · " + Fmt.time(prefs.lastSyncAt()));
        } catch (Exception e) {
            Log.w("moment-sync", "同步到 " + ip + " 失败", e);
            if (manual) state("没连上 " + ip + "（" + shortErr(e) + "）· 等它上线会自动补");
        } finally {
            close(sock, in, out);
        }
    }

    /** 本机 mediaDir 里已有的文件名清单，用于让对方跳过重复传输。 */
    private JSONArray haveMedia() {
        JSONArray a = new JSONArray();
        try {
            File[] fs = new Store(app).mediaDir.listFiles();
            if (fs != null) for (File f : fs) if (f.isFile()) a.put(f.getName());
        } catch (Exception ignored) {}
        return a;
    }

    private static String shortErr(Exception e) {
        String s = e == null ? "" : e.getClass().getSimpleName();
        if (s.contains("Timeout")) return "超时";
        if (s.contains("Connect") || s.contains("Refused")) return "连不上";
        if (s.contains("EOF") || s.contains("Socket")) return "连接中断";
        return s.isEmpty() ? "未知" : s;
    }

    // ---------- 推送：只发对方有权看的记录 ----------

    private void pushTo(Wire w, String peerId, long since, JSONArray have) throws Exception {
        Db db = new Db(app);
        Prefs prefs = new Prefs(app);
        Set<String> already = new HashSet<>();
        if (have != null) {
            for (int i = 0; i < have.length(); i++) {
                String n = have.optString(i, "");
                if (!n.isEmpty()) already.add(n);
            }
        }
        try {
            JSONObject push = new JSONObject();
            push.put("t", Models.MSG_PUSH);

            JSONArray ens = new JSONArray();
            Set<String> media = new HashSet<>();
            final java.util.List<Models.Entry> toSend = db.shareableFor(peerId, since, 300);
            for (Models.Entry e : toSend) {
                ens.put(Payload.entryJson(e));
                for (Models.Att a : e.allMediaAtts()) media.add(a.path);
            }
            push.put("entries", ens);

            JSONArray evs = new JSONArray();
            for (Models.SyncEvent e : db.eventsSince(since, 200)) {
                // 只发广播事件和「发给这台」的事件；主手机也不该看到别人的授权细节
                if (e.target == null || e.target.isEmpty() || e.target.equals(peerId))
                    evs.put(Payload.eventJson(e));
            }
            push.put("events", evs);

            // 权限兜底：本机原创、但对方不该再持有的记录（收回可见性 / 已删除）。
            // 哪怕授权事件丢了，只要对方同步一次就必定消失，不再「有时在有时不在」。
            JSONArray purge = new JSONArray();
            for (String id : db.purgeIdsFor(peerId, since, 300)) purge.put(id);
            push.put("purge", purge);

            // 中转的加密信封：把本机攒的所有待投信封都给对方，
            // 对方若是收件人就解开，不是就只存密文（它解不开），等目标上线再转。
            JSONArray envs = new JSONArray();
            for (Models.Device d : db.devices(true)) {
                for (Models.Envelope e : db.envelopesFor(d.id, 60)) {
                    envs.put(Payload.envelopeJson(e));
                }
            }
            push.put("envelopes", envs);

            JSONObject cfg = new JSONObject();
            cfg.put("admin", prefs.adminId());
            cfg.put("group", prefs.groupId());
            cfg.put("epoch", prefs.epoch());
            cfg.put("apikey", prefs.amapKey());
            // 只有主手机下发恢复码哈希；普通成员不显示、也不生成自己的那份
            if (prefs.isAdmin())
                cfg.put("transfer_hash", Crypto.sha256Hex(prefs.transferCode()));
            // 推之前把本机资料刷成最新：改名 / 换头像后对方这次同步就能拿到，
            // 不必等 App 重启才重建名册。
            Models.Device self = db.device(prefs.deviceId());
            if (self != null) {
                self.name = prefs.deviceName();
                self.avatar = prefs.avatar();
                self.profileRev = prefs.profileRev();
                db.putDevice(self);
            }
            JSONArray roster = new JSONArray();
            for (Models.Device d : db.devices(false)) roster.put(Payload.deviceJson(d));
            cfg.put("roster", roster);
            push.put("config", cfg);

            // v2.3：本子列表也随同步自动对齐，任意本人设备新建/重命名的本子全员可见
            JSONArray nbs = new JSONArray();
            for (Models.Notebook nb : db.allNotebooks()) nbs.put(Payload.notebookJson(nb));
            push.put("notebooks", nbs);

            w.send(push);

            // 推送帧已成功发出：作者这边记「已送达」；本机改过的别人记录清掉回传标记。
            // 送达口径按用户定的：同步到那台设备、界面上已经出现就算，不做点开回执。
            long sentAt = System.currentTimeMillis();
            for (Models.Entry e : toSend) {
                if (e.origin == 1) db.clearPendingEdit(e.id);
                else db.markDelivered(e.id, peerId, sentAt);
            }

            // 对方已经收到的附件直接跳过。以前每轮都把全部共享记录的所有附件重发一遍，
            // 只要有一个大视频，水位线就永远推不动 → 每次从头卡在同一个视频上。
            Store store = new Store(app);
            for (String path : media) {
                File f = store.file(path);
                if (f == null || !f.exists()) continue;
                if (already.contains(f.getName())) continue;
                sendMedia(w, f);
            }
        } finally {
            db.close();
        }
    }

    private void sendMedia(Wire w, File f) throws Exception {
        // 流式分块读，不把整个视频读进内存（旧版 readAll 遇到大视频容易 OOM，
        // 服务端线程一崩这一轮就悄无声息地断了）
        long size = f.length();
        int total = (int) ((size + CHUNK - 1) / CHUNK);
        if (total == 0) total = 1;
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            byte[] buf = new byte[CHUNK];
            for (int i = 0; i < total; i++) {
                int n = in.read(buf);
                if (n <= 0) break;
                JSONObject o = new JSONObject();
                o.put("t", Models.MSG_MEDIA);
                o.put("name", f.getName());
                o.put("idx", i);
                o.put("total", total);
                o.put("bytes", Crypto.b64(java.util.Arrays.copyOfRange(buf, 0, n)));
                w.send(o);
            }
        } finally {
            in.close();
        }
    }

    private final Map<String, byte[][]> mediaParts = new HashMap<>();

    private void applyMedia(JSONObject f) {
        try {
            String name = f.optString("name", "");
            int idx = f.optInt("idx", 0);
            int total = f.optInt("total", 1);
            byte[] chunk = Crypto.unb64(f.optString("bytes", ""));
            if (name.isEmpty() || chunk == null) return;
            synchronized (mediaParts) {
                byte[][] parts = mediaParts.get(name);
                if (parts == null) { parts = new byte[total][]; mediaParts.put(name, parts); }
                if (idx < total) parts[idx] = chunk;
                boolean all = true;
                for (byte[] p : parts) if (p == null) { all = false; break; }
                if (!all) return;
                int len = 0;
                for (byte[] p : parts) len += p.length;
                byte[] data = new byte[len];
                int at = 0;
                for (byte[] p : parts) { System.arraycopy(p, 0, data, at, p.length); at += p.length; }
                mediaParts.remove(name);
                Store store = new Store(app);
                File dest = new File(store.mediaDir, safeName(name));
                if (!dest.exists()) {
                    FileOutputStream fo = new FileOutputStream(dest);
                    fo.write(data);
                    fo.close();
                }
            }
        } catch (Exception ignored) {}
    }

    private static String safeName(String n) {
        return new File(n).getName();
    }

    private static byte[] readAll(File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toByteArray();
    }

    // ---------- 接收合并 ----------

    private static boolean eqS(String a, String b) {
        return (a == null ? "" : a).equals(b == null ? "" : b);
    }

    private boolean applyPush(JSONObject f, String fromId) {
        Db db = new Db(app);
        Prefs prefs = new Prefs(app);
        boolean changed = false;
        try {
            JSONObject cfg = f.optJSONObject("config");
            if (cfg != null) {
                String group = cfg.optString("group", "");
                if (!group.isEmpty() && !group.equals(prefs.groupId()) && !prefs.hasAdmin()) {
                    prefs.groupId(group);
                }
                String admin = cfg.optString("admin", "");
                if (!admin.isEmpty() && (!prefs.hasAdmin() || fromId.equals(admin))) {
                    prefs.adminId(admin);
                }
                long epoch = cfg.optLong("epoch", prefs.epoch());
                if (epoch > prefs.epoch()) prefs.epoch(epoch);
                String key = cfg.optString("apikey", "");
                if (!key.isEmpty() && !prefs.hasAmapKey()) prefs.amapKey(key);
                String th = cfg.optString("transfer_hash", "");
                if (!th.isEmpty()) prefs.adminTransferHash(th);
                boolean fromAdmin = !prefs.adminId().isEmpty() && prefs.adminId().equals(fromId);

                JSONArray roster = cfg.optJSONArray("roster");
                if (roster != null) {
                    for (int i = 0; i < roster.length(); i++) {
                        Models.Device d = Payload.parseDevice(roster.optJSONObject(i));
                        if (d == null) continue;
                        if (d.id.equals(prefs.deviceId())) {
                            // 本机头像与名字永远以本机为准；但若主手机调整了本机的本人/外人身份或移除状态，立即同步
                            Models.Device me = db.device(d.id);
                            if (me != null && fromAdmin) {
                                if (!eqS(me.role, d.role) || !eqS(me.guestPerm, d.guestPerm)
                                        || !eqS(me.status, d.status)) {
                                    me.role = d.role;
                                    me.guestPerm = d.guestPerm;
                                    me.status = d.status;
                                    db.putDevice(me);
                                    changed = true;
                                    if (Models.DEV_REMOVED.equals(d.status)) onKicked();
                                }
                            }
                            continue;
                        }
                        Models.Device old = db.device(d.id);
                        if (old == null
                                || !eqS(old.name, d.name)
                                || !eqS(old.avatar, d.avatar)
                                || !eqS(old.status, d.status)
                                || !eqS(old.role, d.role)
                                || !eqS(old.guestPerm, d.guestPerm)
                                || old.isAdmin != d.isAdmin) {
                            changed = true;
                        }
                        if (old != null && old.profileRev > d.profileRev) {
                            d.name = old.name;
                            d.avatar = old.avatar;
                            d.profileRev = old.profileRev;
                        }
                        // 非主手机转发的名册：若对方不是主手机，不覆盖已知的主手机移除/角色设定（除非本机还没这台设备）
                        if (old != null && !fromAdmin && prefs.isAdmin()) {
                            d.role = old.role;
                            d.guestPerm = old.guestPerm;
                            d.status = old.status;
                            d.isAdmin = old.isAdmin;
                        }
                        db.putDevice(d);
                    }
                }
                prefs.paired(true);
            }

            JSONArray nbs = f.optJSONArray("notebooks");
            if (nbs != null) {
                List<Models.Notebook> curBooks = db.allNotebooks();
                for (int i = 0; i < nbs.length(); i++) {
                    Models.Notebook nb = Payload.parseNotebook(nbs.optJSONObject(i));
                    if (nb == null) continue;
                    boolean foundSame = false;
                    for (Models.Notebook x : curBooks) {
                        if (nb.id.equals(x.id) && eqS(nb.name, x.name) && nb.deleted == x.deleted) {
                            foundSame = true;
                            break;
                        }
                    }
                    if (!foundSame) changed = true;
                    db.mergeNotebook(nb);
                }
            }

            Models.Device senderDev = db.device(fromId);
            boolean senderIsOwner = (senderDev == null || senderDev.isOwnerDevice());

            JSONArray ens = f.optJSONArray("entries");
            if (ens != null) {
                for (int i = 0; i < ens.length(); i++) {
                    Models.Entry e = Payload.parseEntry(ens.optJSONObject(i));
                    if (e == null || Models.PENDING.equals(e.state)) continue;
                    Models.Entry local = db.entry(e.id);
                    boolean isMine = prefs.deviceId().equals(e.deviceId);
                    if (local != null) {
                        // 不论谁发来，原稿正文/原稿附件/原稿位置与首次发布时间一律锁死不可篡改
                        if (!local.canEdit(fromId, senderIsOwner)) continue;
                        e.origin = isMine ? 0 : local.origin;
                        e.createdAt = local.createdAt;
                        e.publishedAt = local.publishedAt;
                        e.tzId = local.tzId;
                        e.notebookId = local.notebookId;
                        e.deviceId = local.deviceId;
                        e.text = local.text;
                        e.lat = local.lat;
                        e.lon = local.lon;
                        e.accuracy = local.accuracy;
                        e.address = (local.address != null && !local.address.isEmpty())
                                ? local.address : e.address;
                        e.locationAt = local.locationAt;
                        e.atts.clear();
                        e.atts.addAll(local.atts);
                        if (!senderIsOwner) {
                            e.state = local.state;
                            e.visibility = local.visibility;
                            e.sharedTo = local.sharedTo;
                            e.editableTo = local.editableTo;
                            e.editAll = local.editAll;
                        }
                    } else {
                        e.origin = isMine ? 0 : 1;
                    }
                    if (e.lastOpAt <= 0) e.lastOpAt = System.currentTimeMillis();
                    if (db.mergeRemote(e)) changed = true;
                }
            }
            JSONArray evs = f.optJSONArray("events");
            if (evs != null) {
                for (int i = 0; i < evs.length(); i++) {
                    applyEvent(Payload.parseEvent(evs.optJSONObject(i)), db, prefs);
                    changed = true;
                }
            }
            // 权限兜底：仅外人设备在作者收回可见性时清理本地共享副本；本人设备全部保留
            Models.Device myDev = db.device(prefs.deviceId());
            boolean amOwner = (myDev == null || myDev.isOwnerDevice());
            if (!amOwner) {
                JSONArray pg = f.optJSONArray("purge");
                if (pg != null) {
                    for (int i = 0; i < pg.length(); i++) {
                        String id = pg.optString(i, "");
                        if (!id.isEmpty()) {
                            deleteSharedEntry(db, id);
                            changed = true;
                        }
                    }
                }
            }
            JSONArray envs = f.optJSONArray("envelopes");
            if (envs != null) {
                for (int i = 0; i < envs.length(); i++) {
                    Models.Envelope e = Payload.parseEnvelope(envs.optJSONObject(i));
                    if (e == null) continue;
                    if (prefs.deviceId().equals(e.toDevice)) {
                        openEnvelope(e, db);
                        changed = true;
                    } else db.putEnvelope(e);
                }
            }
            GeoTasks.retry(app);
            return changed;
        } catch (Exception ignored) {
            return changed;
        } finally {
            db.close();
        }
    }

    private void applyEvent(Models.SyncEvent ev, Db db, Prefs prefs) {
        if (ev == null || ev.id == null) return;
        JSONObject p;
        try { p = new JSONObject(ev.payloadJson == null ? "{}" : ev.payloadJson); }
        catch (Exception e) { return; }

        if (Models.EV_REMOVE_DEVICE.equals(ev.kind)) {
            String id = p.optString("device", "");
            if (!id.isEmpty()) db.removeDevice(id);
            long ep = p.optLong("epoch", 0);
            if (ep > prefs.epoch()) prefs.epoch(ep);
            // 被踢的那台自己会清掉「别人写的」；其它设备保留它以前授权出去的内容
            if (prefs.deviceId().equals(id)) onKicked();
        } else if (Models.EV_REKEY.equals(ev.kind)) {
            long ep = p.optLong("epoch", 0);
            if (ep > prefs.epoch()) prefs.epoch(ep);
        } else if (Models.EV_GRANT.equals(ev.kind)) {
            String entry = p.optString("entry", "");
            String who = p.optString("device", "");
            Models.Entry e = db.entry(entry);
            if (e != null && !who.isEmpty()) {
                String s = e.sharedTo == null ? "" : e.sharedTo;
                if (!("," + s + ",").contains("," + who + ",")) {
                    e.sharedTo = s.isEmpty() ? who : s + "," + who;
                    e.visibility = Models.VIS_MEMBERS;
                    db.setVisibility(e.id, e.visibility, e.sharedTo);
                }
            }
        } else if (Models.EV_REVOKE.equals(ev.kind)) {
            String entry = p.optString("entry", "");
            String who = p.optString("device", "");
            Models.Entry e = db.entry(entry);
            if (e != null && e.origin == 1) {
                ArrayList<String> keep = new ArrayList<>();
                for (String s : (e.sharedTo == null ? "" : e.sharedTo).split(",")) {
                    if (!s.isEmpty() && !s.equals(who)) keep.add(s);
                }
                String joined = android.text.TextUtils.join(",", keep);
                db.setVisibility(e.id, keep.isEmpty() ? Models.VIS_PRIVATE : Models.VIS_MEMBERS,
                        joined);
                if (prefs.deviceId().equals(who)) deleteSharedEntry(db, entry);
            }
            dropEntryEnvelopes(db, entry);
        } else if (Models.EV_PURGE_ENTRY.equals(ev.kind)) {
            // 作者把权限收回成「仅自己可看」：群里每台设备把那条共享副本从本地删掉
            String entry = p.optString("entry", "");
            if (!entry.isEmpty()) deleteSharedEntry(db, entry);
            dropEntryEnvelopes(db, entry);
        } else if (Models.EV_CONFIG.equals(ev.kind)) {
            // 高德 Key：本机没填才接收，用户手填的永远优先
            String key = p.optString("apikey", "");
            if (!key.isEmpty() && !prefs.hasAmapKey()) prefs.amapKey(key);
            // 主手机由用户手动指定；收到广播只记录「谁是主手机」，不自动把本机升为管理员
            String admin = p.optString("admin", "");
            if (!admin.isEmpty() && !prefs.hasAdmin()) prefs.adminId(admin);
            long ep = p.optLong("epoch", 0);
            if (ep > prefs.epoch()) prefs.epoch(ep);
            String th = p.optString("transfer_hash", "");
            if (!th.isEmpty()) prefs.adminTransferHash(th);
        } else if (Models.EV_PURGE_SHARED.equals(ev.kind)) {
            db.purgeSharedNotOwn(prefs.deviceId());
        }
        db.addEvent(ev);   // 事件也继续转发，保证群里每台都收到
    }

    /** 删掉「别人写、共享给我」的那条副本；自己原创的记录永远不动。 */
    private void deleteSharedEntry(Db db, String id) {
        if (id == null || id.isEmpty()) return;
        try {
            Models.Entry e = db.entry(id);
            if (e == null || e.origin != 1) return;
            ArrayList<String> paths = new ArrayList<>();
            for (Models.Att a : e.allMediaAtts()) paths.add(a.path);
            db.hardDelete(id);
            // 同名媒体可能被别的记录共用，确认无人引用才删文件
            Store store = new Store(app);
            for (String p : paths) {
                if (db.mediaUsed(p)) continue;
                File f = store.file(p);
                if (f != null && f.exists()) f.delete();
            }
        } catch (Exception ignored) {}
    }

    /** 清掉本机暂存/中转的、装着这条记录的离线信封，防止撤销后又被投递回来。 */
    private void dropEntryEnvelopes(Db db, String entryId) {
        if (entryId == null || entryId.isEmpty()) return;
        ArrayList<String> ids = new ArrayList<>();
        for (Models.Device d : db.devices(true)) ids.add(envelopeId(entryId, d.id));
        db.dropEnvelopes(ids);
    }

    /**
     * 把一条记录封成「只有目标设备能解开」的密文，交在线设备暂存转发。
     * 中转设备只存密文，本机也解不开别人的信封。
     * 幂等：id 由 entryId+target 派生，同一条不会重复堆积。
     */
    public static String envelopeId(String entryId, String targetId) {
        return "env-" + Crypto.sha256Hex(entryId + "|" + targetId).substring(0, 24);
    }

    public void queueEnvelope(Models.Entry e, String targetId) {
        if (app == null || e == null || targetId == null) return;
        try {
            Db db = new Db(app);
            Models.Device d = db.device(targetId);
            if (d == null || d.pubKey == null || d.pubKey.isEmpty()) { db.close(); return; }
            PublicKey targetPub = Crypto.publicKey(d.pubKey);
            if (targetPub == null) { db.close(); return; }
            String envId = envelopeId(e.id, targetId);
            if (db.hasEnvelope(envId)) { db.close(); return; }

            JSONObject body = new JSONObject();
            JSONArray arr = new JSONArray();
            arr.put(Payload.entryJson(e));
            body.put("entries", arr);

            KeyPair eph = Crypto.ephemeral();
            byte[] salt = "moment-envelope".getBytes("UTF-8");
            byte[] key = Crypto.sessionKey(eph.getPrivate(), targetPub, salt,
                    Crypto.encodeKey(targetPub));
            byte[] ephBytes = eph.getPublic().getEncoded();
            byte[] sealed = Crypto.seal(key, body.toString().getBytes("UTF-8"),
                    envId.getBytes("UTF-8"));
            byte[] head = new byte[2];
            head[0] = (byte) (ephBytes.length >> 8);
            head[1] = (byte) ephBytes.length;
            byte[] blob = Crypto.concat(Crypto.concat(head, ephBytes), sealed);

            Models.Envelope env = new Models.Envelope();
            env.id = envId;
            env.toDevice = targetId;
            env.fromDevice = new Prefs(app).deviceId();
            env.kind = "ENTRY";
            env.cipher = Crypto.b64(blob);
            env.createdAt = System.currentTimeMillis();
            db.putEnvelope(env);
            db.close();
        } catch (Exception ignored) {}
    }

    /** 发布 / 改权限时，把对每台可见设备都封一份，离线也能靠在线设备中转拿到。 */
    public void queueForAllRecipients(Models.Entry e) {
        if (app == null || e == null) return;
        Db db = new Db(app);
        String me = new Prefs(app).deviceId();
        try {
            for (Models.Device d : db.devices(true)) {
                if (d.id.equals(me)) continue;
                if (e.visibleTo(d.id)) queueEnvelope(e, d.id);
            }
        } finally { db.close(); }
    }

    /** 发给自己的信封：用本机长期私钥解开。中转设备没有这把私钥，永远看不到内容。 */
    private void openEnvelope(Models.Envelope env, Db db) {
        try {
            byte[] blob = Crypto.unb64(env.cipher);
            if (blob == null || blob.length < 100) return;
            int n = (blob[0] & 0xff) << 8 | (blob[1] & 0xff);
            byte[] ephBytes = new byte[n];
            System.arraycopy(blob, 2, ephBytes, 0, n);
            byte[] payload = new byte[blob.length - 2 - n];
            System.arraycopy(blob, 2 + n, payload, 0, payload.length);
            PublicKey senderEph = Crypto.publicKey(Crypto.b64(ephBytes));
            if (senderEph == null) return;
            byte[] key = Crypto.sessionKey(Crypto.identity(app).getPrivate(), senderEph,
                    ("moment-envelope").getBytes("UTF-8"),
                    Crypto.encodeKey(Crypto.identity(app).getPublic()));
            byte[] plain = Crypto.open(key, payload, env.id.getBytes("UTF-8"));
            if (plain == null) return;
            JSONObject o = new JSONObject(new String(plain, "UTF-8"));
            JSONArray ens = o.optJSONArray("entries");
            if (ens != null) {
                for (int i = 0; i < ens.length(); i++) {
                    Models.Entry e = Payload.parseEntry(ens.optJSONObject(i));
                    if (e != null) { e.origin = 1; db.mergeRemote(e); }
                }
            }
            db.dropEnvelopes(java.util.Collections.singletonList(env.id));
        } catch (Exception ignored) {}
    }

    private void onKicked() {
        if (app == null) return;
        Prefs prefs = new Prefs(app);
        prefs.paired(false);
        prefs.adminId("");
        state("已被移出同步组 · 已有记录完整保留，停止后续同步");
    }

    // ---------- 主手机：配对授权 ----------

    public String beginPair() {
        pairCode = Prefs.randomDigits(6);
        pairUntil = System.currentTimeMillis() + 3 * 60 * 1000L;
        pairingHint = "在另一台设备点「加入这个群」，输入配对码 " + pairCode
                + "；然后核对两边显示的 6 位核对码是否一致。";
        state("等待新设备配对…");
        return pairCode;
    }

    public String pairingCode() {
        return System.currentTimeMillis() < pairUntil ? pairCode : null;
    }
    public String pairingHint() { return pairingHint; }
    public String lastSas() { return lastSas; }
    public boolean hasPending() { return pending != null; }
    public String pendingName() { return pending == null ? "" : pending.name; }

    public void confirmPair(boolean ok) {
        confirmPair(ok, Models.ROLE_SELF, Models.GUEST_SELECTED);
    }

    public void confirmPair(boolean ok, String role, String guestPerm) {
        PendingPair p = pending;
        if (p != null) {
            p.approved = ok;
            p.role = (role == null || role.isEmpty()) ? Models.ROLE_SELF : role;
            p.guestPerm = (guestPerm == null || guestPerm.isEmpty()) ? Models.GUEST_SELECTED : guestPerm;
            p.latch.countDown();
        }
    }

    public void cancelPair() {
        pairCode = null;
        pairUntil = 0;
        confirmPair(false);
    }

    private void doPairServer(DataInputStream in, DataOutputStream out, Hello first) {
        PendingPair pp = new PendingPair();
        pp.id = first.id;
        pp.name = first.name;
        pp.model = first.model;
        pp.longPub = first.longPub;
        pending = pp;
        try {
            if (pairCode == null || System.currentTimeMillis() > pairUntil
                    || !pairCode.equals(first.code)) {
                plain(out, "deny", "配对码不对，或主手机没在等待添加");
                return;
            }
            KeyPair eph = Crypto.ephemeral();
            byte[] saltB = Crypto.nonce(16);
            byte[] saltA = Crypto.unb64(first.salt);
            if (saltA == null) return;

            PublicKey peerLong = Crypto.publicKey(first.longPub);
            PublicKey peerEph = Crypto.publicKey(first.ephPub);
            if (peerLong == null || peerEph == null) return;
            byte[] shared = Crypto.sessionKey(eph.getPrivate(), peerEph,
                    Crypto.concat(saltA, saltB), context(
                            Crypto.encodeKey(Crypto.identity(app).getPublic()), first.longPub));
            lastSas = Crypto.sas(shared, Crypto.unb64(first.ephPub),
                    eph.getPublic().getEncoded());

            // 先把主手机一侧的临时公钥与 salt 发给对方，让它算同一个核对码
            JSONObject ack = new JSONObject();
            ack.put("t", "pair_ack");
            ack.put("eph", Crypto.encodeKey(eph.getPublic()));
            ack.put("salt", Crypto.b64(saltB));
            ack.put("sas", lastSas);
            byte[] ab = ack.toString().getBytes("UTF-8");
            out.writeInt(ab.length);
            out.write(ab);
            out.flush();

            // 等用户在本机确认「两台显示的核对码一致」
            if (!pp.latch.await(2, TimeUnit.MINUTES) || !pp.approved) {
                plain(out, "deny", "主手机没有确认这次添加");
                return;
            }
            writeHello(out, eph, saltB, "hello", null);

            Db db = new Db(app);
            Models.Device old = db.device(first.id);
            Models.Device d = old != null ? old : new Models.Device();
            d.id = first.id;
            d.name = first.name;
            d.model = first.model;
            d.pubKey = first.longPub;
            d.fingerprint = Crypto.fingerprint(peerLong);
            d.status = Models.DEV_ACTIVE;
            if (d.joinedAt <= 0) d.joinedAt = System.currentTimeMillis();
            d.lastSeen = System.currentTimeMillis();
            d.isAdmin = 0;
            d.role = pp.role;
            d.guestPerm = pp.guestPerm;
            db.putDevice(d);
            // 重新加回的设备重置水位线，立即补齐允许它看的全部历史内容及它自己写过的记录
            db.setCfg("push_" + first.id, "0");
            db.close();
            pairCode = null;

            Wire w = new Wire();
            w.in = in; w.out = out; w.key = shared; w.peerId = first.id;
            w.sendDir = 2; w.recvDir = 1;
            JSONObject req = w.recv();
            if (Models.MSG_PULL.equals(req.optString("t"))) {
                pushTo(w, first.id, 0, req.optJSONArray("have"));
                JSONObject done = new JSONObject();
                done.put("t", Models.MSG_DONE);
                w.send(done);
                Db wdb2 = new Db(app);
                wdb2.setCfg("push_" + first.id, String.valueOf(wdb2.nextRev() - 1));
                wdb2.close();
            }
            state("已收到新内容 · 已添加「" + first.name + "」");
        } catch (Exception ignored) {
        } finally {
            pending = null;
        }
    }

    /** 新设备：拿着配对码去找主手机。 */
    public void join(final String ip, final String code, final Listener cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                Socket sock = null;
                DataInputStream in = null;
                DataOutputStream out = null;
                try {
                    sock = new Socket();
                    sock.connect(new InetSocketAddress(ip, TCP_PORT), 6000);
                    sock.setSoTimeout(120_000);
                    in = new DataInputStream(sock.getInputStream());
                    out = new DataOutputStream(sock.getOutputStream());

                    KeyPair eph = Crypto.ephemeral();
                    byte[] saltA = Crypto.nonce(16);
                    writeHello(out, eph, saltA, "pair", code);

                    String ack = readPlainString(in);
                    JSONObject a = new JSONObject(ack);
                    if (!"pair_ack".equals(a.optString("t"))) {
                        postCb(cb, "配对没成功：" + a.optString("msg", "对方拒绝了"));
                        return;
                    }
                    byte[] saltB = Crypto.unb64(a.optString("salt", ""));
                    PublicKey peerEph = Crypto.publicKey(a.optString("eph", ""));
                    if (saltB == null || peerEph == null) return;
                    Hello second = readHello(in);
                    if (!"hello".equals(second.type)) return;
                    final byte[] key = Crypto.sessionKey(eph.getPrivate(), peerEph,
                            Crypto.concat(saltA, saltB), context(
                                    Crypto.encodeKey(Crypto.identity(app).getPublic()),
                                    second.longPub));
                    // 自己算核对码，不直接信服务端发来的那个数字：
                    // 中间人若替换了公钥，两边算出来的 6 位数就不一致。
                    String mine = Crypto.sas(key, eph.getPublic().getEncoded(),
                            Crypto.unb64(a.optString("eph", "")));
                    String theirs = a.optString("sas", "");
                    if (!mine.equals(theirs)) {
                        postCb(cb, "核对码不一致，可能有设备在中间冒充，已中止配对");
                        return;
                    }
                    lastSas = mine;

                    Wire w = new Wire();
                    w.in = in; w.out = out; w.key = key; w.peerId = second.id;
                    JSONObject pull = new JSONObject();
                    pull.put("t", Models.MSG_PULL);
                    pull.put("since", 0L);
                    w.send(pull);

                    boolean more = true;
                    while (more) {
                        JSONObject f = w.recv();
                        String t = f.optString("t", "");
                        if (Models.MSG_PUSH.equals(t)) applyPush(f, second.id);
                        else if (Models.MSG_MEDIA.equals(t)) applyMedia(f);
                        else if (Models.MSG_DONE.equals(t)) more = false;
                    }
                    new Prefs(app).rememberPeerIp(second.id, ip);
                    new Prefs(app).paired(true);
                    state("已收到新内容 · 已加入群（核对码 " + lastSas + "）");
                    postCb(cb, "OK|" + lastSas);
                    kick(false);
                } catch (Exception e) {
                    postCb(cb, "配对没连上：" + e.getMessage());
                } finally {
                    close(sock, in, out);
                }
            }
        }, "moment-join").start();
    }

    /** 网络线程的回调一律切回主线程，避免子线程碰 UI 崩掉。 */
    private void postCb(final Listener cb, final String s) {
        if (cb == null) return;
        ui.post(new Runnable() {
            @Override public void run() { cb.changed(s); }
        });
    }

    private String readPlainString(DataInputStream in) throws Exception {
        int len = in.readInt();
        if (len <= 0 || len > 64 * 1024) throw new Exception("bad reply");
        byte[] b = new byte[len];
        in.readFully(b);
        return new String(b, "UTF-8");
    }

    // ---------- 触发：自动为主，手动只兜底 ----------

    /** 网络恢复 / 打开 App / 前台服务周期 都调这里；不依赖用户点按钮。 */
    public void kick(final boolean manual) {
        if (app == null) return;
        ensureAlive();
        if (syncing) {
            if (System.currentTimeMillis() - lastRound < 40_000) {
                if (manual) state("正在同步…");
                return;
            }
            syncing = false;
        }
        final Prefs prefs = new Prefs(app);
        final boolean hasRelay = prefs.relayEnabled() && !prefs.relayUrl().trim().isEmpty();
        final boolean wifi = onWifi(app);
        if (!wifi && !hasRelay) {
            state("未连接 WiFi · 连上同一 WiFi 或启用 NAS 服务器即可自动同步");
            return;
        }
        if (System.currentTimeMillis() - lastRound < (manual ? 0 : 1000)) return;
        lastRound = System.currentTimeMillis();
        syncing = true;
        state("同步中…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    boolean relayOk = false;
                    boolean relayDirty = false;
                    if (hasRelay) {
                        try {
                            relayDirty = RelaySync.syncOnce(app);
                            relayOk = true;
                            if (relayDirty) {
                                LiveBackup.trigger(app);
                                state("已收到新内容 · NAS/服务器已同步 " + Fmt.time(prefs.lastSyncAt()));
                            }
                        } catch (Exception e) {
                            Log.w("moment-sync", "NAS/服务器同步失败", e);
                            if (manual && !wifi) {
                                state("连不上服务器（" + shortErr(e) + "）");
                            }
                        }
                    }
                    if (wifi) {
                        List<String> ips = liveIps();
                        if (ips.isEmpty()) {
                            beacon();
                            for (int i = 0; i < 4 && ips.isEmpty(); i++) {
                                try { Thread.sleep(500); } catch (InterruptedException e) { break; }
                                ips = liveIps();
                            }
                        }
                        for (String ip : ips) client(ip, TCP_PORT, manual && !relayOk);
                        if (ips.isEmpty()) {
                            if (relayOk) {
                                state((relayDirty ? "已收到新内容 · " : "已通过服务器同步 · ")
                                        + Fmt.time(prefs.lastSyncAt()));
                            } else {
                                state("等对方上线 · 同一 WiFi 即可自动同步");
                            }
                        }
                    } else if (relayOk && !relayDirty) {
                        state("已通过服务器同步 · " + Fmt.time(prefs.lastSyncAt()));
                    }
                } finally {
                    syncing = false;
                }
            }
        }, "moment-kick").start();
    }

    /** 优先用实时广播发现的在线设备，其次兜底尝试历史成功连过的设备 IP（防路由器拦截 UDP 广播）。 */
    private List<String> liveIps() {
        List<String> ips = new ArrayList<>();
        synchronized (peers) {
            for (Peer p : peers.values()) {
                if (System.currentTimeMillis() - p.seenAt < 60_000
                        && !ips.contains(p.ip)) ips.add(p.ip);
            }
        }
        Prefs pf = new Prefs(app);
        String manualIp = pf.manualIp();
        if (!manualIp.isEmpty() && !ips.contains(manualIp)) ips.add(manualIp);
        for (String hip : pf.knownPeerIps()) {
            if (hip != null && !hip.isEmpty() && !ips.contains(hip)) ips.add(hip);
        }
        return ips;
    }

    /** 设置页「立即同步」：纯兜底，不点也会自动同步。 */
    public void now() {
        if (app == null) return;
        lastRound = 0;
        kick(true);
    }

    public void state(String s) {
        if (app == null) return;
        new Prefs(app).syncState(s);
        final Listener l = listener;
        if (l != null) ui.post(new Runnable() {
            @Override public void run() { l.changed(s); }
        });
        if (!pageListeners.isEmpty()) {
            final java.util.ArrayList<Listener> copy =
                    new java.util.ArrayList<>(pageListeners);
            ui.post(new Runnable() {
                @Override public void run() {
                    for (Listener p : copy) {
                        try { p.changed(s); } catch (Exception ignored) {}
                    }
                }
            });
        }
    }

    private static void close(Socket s, java.io.InputStream in, java.io.OutputStream out) {
        try { if (in != null) in.close(); } catch (Exception ignored) {}
        try { if (out != null) out.close(); } catch (Exception ignored) {}
        try { if (s != null) s.close(); } catch (Exception ignored) {}
    }

    private Sync() {}
}
