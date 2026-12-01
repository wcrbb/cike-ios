package com.moment.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 前台服务：让自动同步在「退到后台、PIN 已锁屏」时也能继续跑。
 * 触发点：网络恢复广播、周期性轮询、打开 App、以及设置页的手动兜底按钮。
 * 不依赖用户点按钮，点按钮只是再确认一次。
 */
public class SyncService extends Service {

    private static final String CHANNEL = "moment_sync";
    private static final int NOTIFY_ID = 7102;

    private final Handler h = new Handler(Looper.getMainLooper());
    private Runnable loop;
    private BroadcastReceiver net;
    private boolean registered;

    @Override
    public void onCreate() {
        super.onCreate();
        channel();
        startForeground(NOTIFY_ID, buildNotification("自动同步已就绪"));
        Sync.get().start(this);
        Sync.get().listener(new Sync.Listener() {
            @Override public void changed(String state) {
                try {
                    NotificationManager nm =
                            (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm != null) nm.notify(NOTIFY_ID, buildNotification(state));
                } catch (Exception ignored) {}
            }
        });

        // 系统限制：CONNECTIVITY_ACTION 只能动态注册，写进 Manifest 不生效
        net = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (ConnectivityManager.CONNECTIVITY_ACTION.equals(i.getAction())) {
                    Sync.get().kick(false);
                }
            }
        };
        try {
            registerReceiver(net, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
            registered = true;
        } catch (Exception ignored) {}

        loop = new Runnable() {
            @Override public void run() {
                Sync.get().kick(false);
                // 间隔在设置里可改（5 秒 ~ 24 小时）；每轮重新读，改完立刻生效。
                h.postDelayed(this, new Prefs(SyncService.this).syncIntervalMs());
            }
        };
        h.postDelayed(loop, 3000);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();
        if ("NOW".equals(action)) Sync.get().now();
        else if ("RECONFIG".equals(action)) {
            // 设置里改了间隔：把下一轮按新值重排，不用杀进程
            h.removeCallbacks(loop);
            h.postDelayed(loop, 500);
        } else Sync.get().kick(false);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (registered) {
            try { unregisterReceiver(net); } catch (Exception ignored) {}
        }
        Sync.get().listener(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    private void channel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel c = new NotificationChannel(CHANNEL, "自动同步",
                    NotificationManager.IMPORTANCE_LOW);
            c.setDescription("同一 WiFi 下与其他设备对齐记录");
            c.setSound(null, null);
            c.enableVibration(false);
            nm.createNotificationChannel(c);
        }
    }

    private Notification buildNotification(String text) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("此刻 · 自动同步")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        return b.build();
    }
}
