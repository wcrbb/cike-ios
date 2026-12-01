package com.moment.app;

import android.content.Context;
import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 局域网同步的密码学基础：secp256r1 长期身份 + 每次会话临时 ECDH（前向保密）
 * + HKDF-SHA256 + AES-256-GCM + 6 位 SAS 配对码 + 序号防重放。
 * 只用 Android 自带的 JCE，不引第三方库。
 *
 * 长期私钥只写在本机私有目录（files/identity.bin），不进备份、不进日志、不参与同步。
 */
public final class Crypto {
    private static final String CURVE = "secp256r1";
    private static final SecureRandom RND = new SecureRandom();
    private static volatile KeyPair identity;

    public static synchronized KeyPair identity(Context c) {
        if (identity != null) return identity;
        File f = new File(c.getFilesDir(), "identity.bin");
        if (f.exists()) {
            try {
                byte[] all = readAll(f);
                if (all.length > 8) {
                    int n = (all[0] & 0xff) << 24 | (all[1] & 0xff) << 16
                            | (all[2] & 0xff) << 8 | (all[3] & 0xff);
                    int m = (all[4] & 0xff) << 24 | (all[5] & 0xff) << 16
                            | (all[6] & 0xff) << 8 | (all[7] & 0xff);
                    byte[] pub = new byte[n];
                    byte[] prv = new byte[m];
                    System.arraycopy(all, 8, pub, 0, n);
                    System.arraycopy(all, 8 + n, prv, 0, m);
                    KeyFactory kf = KeyFactory.getInstance("EC");
                    PublicKey p = kf.generatePublic(new X509EncodedKeySpec(pub));
                    PrivateKey q = kf.generatePrivate(new PKCS8EncodedKeySpec(prv));
                    identity = new KeyPair(p, q);
                    return identity;
                }
            } catch (Exception ignored) {
                // 读不出来就重新生成，不影响已有记录
            }
        }
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec(CURVE), RND);
            KeyPair kp = g.generateKeyPair();
            byte[] pub = kp.getPublic().getEncoded();
            byte[] prv = kp.getPrivate().getEncoded();
            byte[] out = new byte[8 + pub.length + prv.length];
            putInt(out, 0, pub.length);
            putInt(out, 4, prv.length);
            System.arraycopy(pub, 0, out, 8, pub.length);
            System.arraycopy(prv, 0, out, 8 + pub.length, prv.length);
            FileOutputStream fo = new FileOutputStream(f);
            fo.write(out);
            fo.close();
            identity = kp;
        } catch (Exception e) {
            throw new RuntimeException("无法生成本机身份密钥", e);
        }
        return identity;
    }

    public static KeyPair ephemeral() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec(CURVE), RND);
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static PublicKey publicKey(String b64) {
        try {
            return KeyFactory.getInstance("EC").generatePublic(
                    new X509EncodedKeySpec(Base64.decode(b64, Base64.NO_WRAP)));
        } catch (Exception e) {
            return null;
        }
    }

    public static String encodeKey(java.security.Key k) {
        return Base64.encodeToString(k.getEncoded(), Base64.NO_WRAP);
    }

    /** ECDH → HKDF-SHA256。context 用双方身份公钥的排序拼接，绑定会话双方。 */
    public static byte[] sessionKey(PrivateKey myPrivate, PublicKey peerPublic,
                                    byte[] salt, String context) {
        try {
            KeyAgreement ka = KeyAgreement.getInstance("ECDH");
            ka.init(myPrivate);
            ka.doPhase(peerPublic, true);
            return hkdf(ka.generateSecret(), salt, context.getBytes("UTF-8"), 32);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** RFC5869 的 extract-then-expand，只用 HmacSHA256 实现。 */
    public static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int len) {
        try {
            if (salt == null) salt = new byte[32];
            byte[] prk = hmac(salt, ikm);
            byte[] out = new byte[len];
            byte[] t = new byte[0];
            int pos = 0;
            byte counter = 1;
            while (pos < len) {
                byte[] input = new byte[t.length + info.length + 1];
                System.arraycopy(t, 0, input, 0, t.length);
                System.arraycopy(info, 0, input, t.length, info.length);
                input[input.length - 1] = counter;
                t = hmac(prk, input);
                int n = Math.min(t.length, len - pos);
                System.arraycopy(t, 0, out, pos, n);
                pos += n;
                counter++;
            }
            return out;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        return m.doFinal(data);
    }

    /** 6 位 SAS：双方分别算，肉眼比对，防中间人。salt 里含双方临时公钥。 */
    public static String sas(byte[] shared, byte[] a, byte[] b) {
        try {
            byte[] both;
            if (lexLess(a, b)) { both = concat(a, b); }
            else { both = concat(b, a); }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(shared);
            byte[] h = md.digest(both);
            int v = ((h[0] & 0xff) << 16 | (h[1] & 0xff) << 8 | (h[2] & 0xff)) % 1000000;
            return String.format(java.util.Locale.CHINA, "%06d", v);
        } catch (Exception e) {
            return "000000";
        }
    }

    private static boolean lexLess(byte[] a, byte[] b) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            if ((a[i] & 0xff) != (b[i] & 0xff)) return (a[i] & 0xff) < (b[i] & 0xff);
        }
        return a.length < b.length;
    }

    public static byte[] concat(byte[] a, byte[] b) {
        byte[] o = new byte[a.length + b.length];
        System.arraycopy(a, 0, o, 0, a.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }

    /** 公钥指纹短码：4 组 4 位十六进制，给用户在主手机上核对是不是本人设备。 */
    public static String fingerprint(PublicKey pk) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(pk.getEncoded());
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                if (i == 4) s.append(' ');
                s.append(String.format("%02X", h[i] & 0xff));
            }
            return s.toString();
        } catch (Exception e) {
            return "????";
        }
    }

    /** AES-256-GCM。返回 nonce(12) || ciphertext+tag。aad 绑定序号，防重放/篡改。 */
    public static byte[] seal(byte[] key, byte[] plain, byte[] aad) {
        try {
            byte[] nonce = new byte[12];
            RND.nextBytes(nonce);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            if (aad != null) c.updateAAD(aad);
            byte[] ct = c.doFinal(plain);
            return concat(nonce, ct);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static byte[] open(byte[] key, byte[] blob, byte[] aad) {
        if (blob == null || blob.length < 13) return null;
        try {
            byte[] nonce = new byte[12];
            System.arraycopy(blob, 0, nonce, 0, 12);
            byte[] ct = new byte[blob.length - 12];
            System.arraycopy(blob, 12, ct, 0, ct.length);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            if (aad != null) c.updateAAD(aad);
            return c.doFinal(ct);
        } catch (Exception e) {
            return null;
        }
    }

    public static String b64(byte[] b) {
        return Base64.encodeToString(b, Base64.NO_WRAP);
    }

    public static byte[] unb64(String s) {
        try { return Base64.decode(s, Base64.NO_WRAP); } catch (Exception e) { return null; }
    }

    public static byte[] nonce(int n) {
        byte[] b = new byte[n];
        RND.nextBytes(b);
        return b;
    }

    public static String sha256Hex(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
            StringBuilder o = new StringBuilder();
            for (byte x : h) o.append(String.format("%02x", x & 0xff));
            return o.toString();
        } catch (Exception e) { return ""; }
    }

    private static void putInt(byte[] a, int at, int v) {
        a[at] = (byte) (v >>> 24);
        a[at + 1] = (byte) (v >>> 16);
        a[at + 2] = (byte) (v >>> 8);
        a[at + 3] = (byte) v;
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }

    private Crypto() {}
}
