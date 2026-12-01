package com.moment.app;

import android.app.AlertDialog;
import android.content.Context;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 「谁可以看这一条」选择器：发布前和发布后共用同一套三项。
 * 三项都画成大按钮，当前项打勾；「指定给谁看」再进一层设备名册勾选。
 * 发布后额外挂两项：谁可以修改、已送达名单（发布前没有记录，故不显示）。
 */
public final class VisDialog {

    public interface Pick { void onPick(String visibility, String sharedTo); }

    /** 发布后的两个附加入口；传 null 表示发布前，只显示三项。 */
    public interface Extra {
        String editSummary();
        String deliverySummary();
        void onEditPermission();
        void onDelivery();
    }

    public static void show(final Context c, final List<Models.Device> others,
                            String curVis, final String curShared,
                            final Runnable addDevices, final Pick cb) {
        show(c, others, curVis, curShared, addDevices, cb, null);
    }

    public static void show(final Context c, final List<Models.Device> others,
                            String curVis, final String curShared,
                            final Runnable addDevices, final Pick cb,
                            final Extra extra) {
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout body = Dlg.box(c);

        body.addView(Dlg.item(c, "本人设备可看（默认）",
                "自动同步到你自己的所有手机与平板；外人需「全部可看」权限才可见",
                Models.VIS_OWNERS.equals(curVis), new Runnable() {
                    @Override public void run() {
                        done(holder);
                        cb.onPick(Models.VIS_OWNERS, "");
                    }
                }));

        body.addView(Dlg.item(c, "仅本人私密",
                "只在本人设备间保留，任何外人设备一律不可看",
                Models.VIS_PRIVATE.equals(curVis), new Runnable() {
                    @Override public void run() {
                        done(holder);
                        cb.onPick(Models.VIS_PRIVATE, "");
                    }
                }));

        body.addView(Dlg.item(c, "指定外人设备可看",
                "本人设备照常可见，并从名册勾选允许查看的外人设备",
                Models.VIS_MEMBERS.equals(curVis), new Runnable() {
                    @Override public void run() {
                        done(holder);
                        targets(c, others, curShared, addDevices, cb);
                    }
                }));

        body.addView(Dlg.item(c, "所有人全部可看",
                "本人设备与群内所有外人设备均可看",
                Models.VIS_ALL.equals(curVis), new Runnable() {
                    @Override public void run() {
                        done(holder);
                        cb.onPick(Models.VIS_ALL, "");
                    }
                }));

        if (extra != null) {
            body.addView(Dlg.item(c, "✎  谁可以修改这一条",
                    extra.editSummary() == null ? "默认锁死，给谁开谁才能改" : extra.editSummary(),
                    false, new Runnable() {
                        @Override public void run() {
                            done(holder);
                            extra.onEditPermission();
                        }
                    }));
            body.addView(Dlg.item(c, "👁  已送达名单",
                    extra.deliverySummary() == null ? "看看谁已经同步到了" : extra.deliverySummary(),
                    false, new Runnable() {
                        @Override public void run() {
                            done(holder);
                            extra.onDelivery();
                        }
                    }));
        }

        holder[0] = Dlg.show(c, "谁可以看这一条", body);
    }

    private static void targets(final Context c, final List<Models.Device> others,
                                final String curShared, final Runnable addDevices,
                                final Pick cb) {
        if (others == null || others.isEmpty()) {
            final AlertDialog[] holder = new AlertDialog[1];
            LinearLayout body = Dlg.box(c);
            TextView tip = Ui.tv(c, "名册里还没有其它设备。", 14, Ui.INK, false);
            tip.setPadding(Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 12));
            body.addView(tip);
            LinearLayout bar = Ui.row(c);
            bar.addView(Dlg.action(c, "取消", false, 1f, new Runnable() {
                @Override public void run() { done(holder); }
            }));
            bar.addView(Dlg.action(c, "去添加设备", true, 1.4f, new Runnable() {
                @Override public void run() {
                    done(holder);
                    if (addDevices != null) addDevices.run();
                }
            }));
            body.addView(bar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            holder[0] = Dlg.show(c, "指定给谁看", body);
            return;
        }

        final ArrayList<Models.Device> list = new ArrayList<>(others);
        CharSequence[] names = new CharSequence[list.size()];
        final boolean[] checked = new boolean[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Models.Device d = list.get(i);
            names[i] = d.name + (d.fingerprint == null || d.fingerprint.isEmpty()
                    ? "" : "   " + d.fingerprint);
            checked[i] = ("," + curShared + ",").contains("," + d.id + ",");
        }
        Dlg.multi(c, "指定给谁看", names, checked, new Dlg.OnMulti() {
            @Override public void onDone(boolean[] on) {
                ArrayList<String> ids = new ArrayList<>();
                for (int i = 0; i < list.size(); i++) if (on[i]) ids.add(list.get(i).id);
                String joined = android.text.TextUtils.join(",", ids);
                cb.onPick(ids.isEmpty() ? Models.VIS_PRIVATE : Models.VIS_MEMBERS, joined);
            }
        });
    }

    private static void done(AlertDialog[] holder) {
        if (holder[0] != null) holder[0].dismiss();
    }

    private VisDialog() {}
}
