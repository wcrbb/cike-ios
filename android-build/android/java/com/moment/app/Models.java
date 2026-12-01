package com.moment.app;

import java.util.ArrayList;

/** 全部数据对象。字段与 SQLite 表结构一一对应，也是备份包里的 JSON 结构。 */
public final class Models {

    /** 记录状态：已定稿（只读） / 已删除（墓碑）。
     *  PENDING 仅为兼容旧备份里的「待定稿」保留：v2.1 起点发布即定稿，不再产生这个状态。 */
    public static final String PENDING = "PENDING";
    public static final String FINAL = "FINAL";
    public static final String DELETED = "DELETED";

    /** 可见性：仅单机私密 / 本人所有设备可见（默认） / 指定外人可见 / 群内全员。 */
    public static final String VIS_PRIVATE = "private";
    public static final String VIS_OWNERS = "owners";
    public static final String VIS_MEMBERS = "members";
    public static final String VIS_ALL = "all";

    /** 设备身份与外人默认查看范围 */
    public static final String ROLE_SELF = "self";         // 本人设备：看全部历史与新内容，可改可管
    public static final String ROLE_GUEST = "guest";       // 外人设备：受权限控制，默认不可改不可删
    public static final String GUEST_ALL = "all";          // 外人权限：全部可看
    public static final String GUEST_SELECTED = "selected";// 外人权限：仅选择内容可看

    /** 设备状态 */
    public static final String DEV_ACTIVE = "ACTIVE";
    public static final String DEV_REMOVED = "REMOVED";

    /** 同步事件类型 */
    public static final String EV_GRANT = "GRANT";       // 授权某人看某条
    public static final String EV_REVOKE = "REVOKE";     // 收回授权
    public static final String EV_REMOVE_DEVICE = "REMOVE_DEVICE";
    public static final String EV_REKEY = "REKEY";       // 密钥轮换
    public static final String EV_CONFIG = "CONFIG";     // APIK / 群配置下发
    public static final String EV_PURGE_SHARED = "PURGE_SHARED";
    /** 收回这条记录的可见性：群里每台设备收到后，把别人写的那条从本地硬删（含离线信封）。 */
    public static final String EV_PURGE_ENTRY = "PURGE_ENTRY";

    /** 附件类型 */
    public static final String IMAGE = "IMAGE";
    public static final String VIDEO = "VIDEO";
    public static final String AUDIO = "AUDIO";
    public static final String LIVE_STILL = "LIVE_STILL";
    public static final String LIVE_VIDEO = "LIVE_VIDEO";

    /** 同步消息类型 */
    public static final String MSG_HELLO = "hello";
    public static final String MSG_PAIR = "pair";
    public static final String MSG_PULL = "pull";
    public static final String MSG_PUSH = "push";
    public static final String MSG_MEDIA = "media";
    public static final String MSG_DONE = "done";

    public static String uuid() {
        return java.util.UUID.randomUUID().toString();
    }

    public static final class Notebook {
        public String id;
        public String name;
        public long createdAt;
        public int deleted;
    }

    public static final class Att {
        public String id;
        public String entryId;
        public String kind;
        public String path;      // media/ 目录下的文件名
        public String mime;
        public String sha256;
        public String pairId;    // 实况照片：静图与配套短视频互相指向
        public long durationMs;
        public long sizeBytes;
        public int width;
        public int height;
        public int sortOrder;

        public Att copy() {
            Att c = new Att();
            c.id = id;
            c.entryId = entryId;
            c.kind = kind;
            c.path = path;
            c.mime = mime;
            c.sha256 = sha256;
            c.pairId = pairId;
            c.durationMs = durationMs;
            c.sizeBytes = sizeBytes;
            c.width = width;
            c.height = height;
            c.sortOrder = sortOrder;
            return c;
        }
    }

    /** 单次修改快照：原稿永远保留在 Entry 顶层字段，每次修改追加一条 Revision。 */
    public static final class Revision {
        public String id;
        public String who = "";
        public long at;
        public String text = "";
        public double lat = Double.NaN;
        public double lon = Double.NaN;
        public float accuracy;
        public String address = "";
        public long locationAt;
        public final ArrayList<Att> atts = new ArrayList<>();

        public boolean hasLocation() {
            return !Double.isNaN(lat) && !Double.isNaN(lon);
        }
    }

    public static final class Entry {
        public String id;
        public String notebookId;
        public String text;
        public String tzId;
        public String state;
        public String address;
        public String deviceId;      // 原创设备（作者）
        public long createdAt;      // UTC 毫秒，绝对时刻
        public long publishedAt;    // 定稿时刻
        public long pendingUntil;   // 撤销窗口截止
        public long locationAt;
        public double lat = Double.NaN;
        public double lon = Double.NaN;
        public float accuracy;
        public int schemaVersion = 2;

        // ---- v2/v7 同步与权限（默认本人所有设备自动可见） ----
        public String visibility = VIS_OWNERS;
        public String sharedTo = "";     // 逗号分隔的设备 ID；visibility=all 时忽略
        public long rev;                 // Lamport 逻辑时钟，跨设备合并用
        public long lastOpAt;            // 最后操作时刻；接收方以自己的接收时刻兜底时钟偏差
        public int origin;               // 0 = 本机原创，1 = 同步收到的共享记录

        // ---- v4 可修改权限与留痕 ----
        public String editableTo = "";   // 逗号分隔：被单独授权可修改的设备 ID
        public boolean editAll = false;  // visibility=all 时，是否允许所有设备修改
        public String editedBy = "";     // 最后一次修改者的设备 ID
        public long editedAt = 0;        // 最后一次修改时刻
        public String editLog = "[]";    // JSON 数组：[{"who":"设备ID","at":毫秒}]，随记录同步
        public int editSeq = 0;          // 本机是否已把编辑回传给作者（本机视图标记，不进载荷）

        public final ArrayList<Att> atts = new ArrayList<>();
        /** v6：完整修改版本列表（按时间升序，最后一条即最新修改；原稿在顶层字段永不覆盖）。 */
        public final ArrayList<Revision> revisions = new ArrayList<>();

        public Revision latestRevision() {
            return revisions.isEmpty() ? null : revisions.get(revisions.size() - 1);
        }

        /** 原稿附件 + 历次修改附件（按路径去重），用于同步、备份、存相册与物理清理。 */
        public ArrayList<Att> allMediaAtts() {
            ArrayList<Att> all = new ArrayList<>();
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (Att a : atts) {
                all.add(a);
                if (a.path != null) seen.add(a.path);
            }
            for (Revision r : revisions) {
                for (Att a : r.atts) {
                    String k = a.path == null ? a.id : a.path;
                    if (k != null && seen.contains(k)) continue;
                    if (k != null) seen.add(k);
                    all.add(a);
                }
            }
            return all;
        }

        public boolean hasLocation() {
            return !Double.isNaN(lat) && !Double.isNaN(lon);
        }

        /** 按目标设备的身份（本人设备 vs 外人设备）判断是否可见。 */
        public boolean visibleToDevice(Device target, String targetDeviceId) {
            if (target == null || target.isOwnerDevice()) return true;
            if (targetDeviceId != null && !targetDeviceId.isEmpty()
                    && targetDeviceId.equals(deviceId)) return true;
            if (VIS_ALL.equals(visibility)) return true;
            if (GUEST_ALL.equals(target.guestPerm) && !VIS_PRIVATE.equals(visibility)) return true;
            if (VIS_MEMBERS.equals(visibility)) {
                if (sharedTo == null || sharedTo.isEmpty()) return false;
                return ("," + sharedTo + ",").contains("," + targetDeviceId + ",");
            }
            return false;
        }

        /** 兼容旧调用：无 Device 对象时按常规可见性判断。 */
        public boolean visibleTo(String targetDeviceId) {
            if (VIS_ALL.equals(visibility) || VIS_OWNERS.equals(visibility)) return true;
            if (VIS_MEMBERS.equals(visibility)) {
                if (sharedTo == null || sharedTo.isEmpty()) return false;
                String needle = "," + sharedTo + ",";
                return needle.contains("," + targetDeviceId + ",");
            }
            return false;
        }

        /** 本人所有设备永远可改；外人设备必须看得见且被单独授权（或全员可改）。 */
        public boolean canEdit(String myDeviceId, boolean isAuthorOrOwnerDevice) {
            if (isAuthorOrOwnerDevice) return true;
            if (editAll && (VIS_ALL.equals(visibility) || VIS_OWNERS.equals(visibility))) return true;
            if (editableTo == null || editableTo.isEmpty()) return false;
            return ("," + editableTo + ",").contains("," + myDeviceId + ",");
        }

        public int editCount() {
            if (!revisions.isEmpty()) return revisions.size();
            try {
                org.json.JSONArray a = new org.json.JSONArray(editLog == null ? "[]" : editLog);
                return a.length();
            } catch (Exception ignored) { return 0; }
        }
    }

    /** 设备名册成员。长期公钥只在配对时交换，不进备份包。 */
    public static final class Device {
        public String id;
        public String name;
        public String model;
        public String pubKey;       // Base64 X.509/SubjectPublicKeyInfo
        public String fingerprint;  // 公钥指纹短码，给用户肉眼核对
        public String status = DEV_ACTIVE;
        public long joinedAt;
        public long lastSeen;
        public int isAdmin;
        /** 96×96 JPEG 的 Base64；随设备名册同步，改名/换头像后其它设备刷新即更新。 */
        public String avatar = "";
        /** 资料版本：只有本人改自己这台才自增，用于挡住别人转发来的旧名册。 */
        public long profileRev = 0;
        /** v7：设备身份（self=本人设备，guest=外人设备）与外人查看模式（all=全部可看，selected=选择内容可看）。 */
        public String role = ROLE_SELF;
        public String guestPerm = GUEST_SELECTED;

        public boolean isOwnerDevice() {
            return !ROLE_GUEST.equals(role);
        }
    }

    /** 已送达：作者本机记录「哪台设备、几点收到过这条」。不同步给别的设备。 */
    public static final class Delivery {
        public String entryId;
        public String deviceId;
        public long at;
    }

    /** 同步事件：授权、撤销、移除设备、轮换密钥、配置下发。可暂存转发。 */
    public static final class SyncEvent {
        public String id;
        public String kind;
        public String target;       // 目标设备；空 = 广播
        public String payloadJson;
        public long createdAt;
        public long rev;
        public int delivered;
    }

    /** 离线待投递的加密信封：中转设备只存密文，解不开内容。 */
    public static final class Envelope {
        public String id;
        public String toDevice;
        public String fromDevice;
        public String kind;
        public String cipher;       // Base64(AES-GCM(nonce|ct))，用接收方公钥派生的会话密钥加密
        public long createdAt;
    }

    /** 编辑器草稿：只增不改，发布时才变成 Entry */
    public static final class Draft {
        public String text = "";
        public final ArrayList<Att> atts = new ArrayList<>();
        public boolean hasLocation;
        public double lat = Double.NaN;
        public double lon = Double.NaN;
        public float accuracy;
        public String address;
        public long locationAt;
        public String visibility = VIS_OWNERS;
        public String sharedTo = "";
        public String editableTo = "";   // 发布前也能先指定「谁可以修改」
        public boolean editAll = false;

        public boolean isEmpty() {
            return text.trim().isEmpty() && atts.isEmpty();
        }
    }

    private Models() {}
}
