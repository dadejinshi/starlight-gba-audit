package com.poketools.gba.emulator.gamelib;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.util.Log;
import android.util.Size;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.poketools.gba.emulator.activity.EmulatorActivity;
import com.poketools.gba.emulator.settings.AppSettings;
import com.poketools.gba.emulator.bean.LocalPadConfig;
import com.poketools.gba.emulator.bean.SaveSlot;
import com.poketools.gba.emulator.utils.SaveSlotUtils;
import com.swordfish.libretrodroid.ScreenshotInfo;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * v25 屏幕下巴快捷条：保存 / 调速 / 画面 / 读取四药丸，代码生成
 * 覆盖层挂 decorView，不画进背景、不压游戏画面（落在融合皮肤的
 * 屏幕下巴区；非融合布局时贴底居中半透明）。
 *
 * - 调速：点按循环 1→2→3→4→1，接 EmulatorActivity.setFastForwardSpeed，
 *   当前档常显、>1 变色。加速不变调管线在原生层，此处只切档位。
 * - 画面：落槽→放大→全屏循环。改运行时 LocalPadConfig 的 viewport
 *   RectF 后反射触发 private updateGameViewport，不写 layout.json、
 *   不锁死用户布局；落槽恢复进入时原 viewport。
 * - 保存/读取：SaveSlotUtils 指定槽（0=快捷、1-4=普通），当前槽
 *   点按执行、长按选槽；空槽读取置灰、点按震动+提示；读取前备份
 *   当前状态到内存，撤销药丸出现 8 秒可回滚。存档格式与原版共用。
 * - 药丸按下：下移+纵缩13%（照参照参数量级），松手恢复。
 *
 * 挂载点：FloatBall.attach（EmulatorActivity onCreate/loadNewRom
 * 既有钩子）转发到这里，重复 attach 只保留一份覆盖层。
 */
public final class ChinBar {
    private static final String PREF = "gamelib_pref";
    private static final String TAG = "starlight_chinbar";
    private static final int[] SPEEDS = {1, 2, 3, 4};
    private static final String[] SCREEN_NAMES = {"落槽", "放大", "全屏"};
    private static final String[] SLOT_NAMES = {"快捷", "1", "2", "3", "4"};

    // 屏幕槽分数（与 PadBuiltin 融合 viewport / 背景槽一致）与黑框下巴底
    private static final RectF SLOT_P = new RectF(0.0600f, 0.0670f, 0.9400f, 0.3334f);
    private static final RectF SLOT_L = new RectF(0.2437f, 0.0600f, 0.7563f, 0.8127f);
    private static final float BEZEL_BOTTOM_P = 0.385f;
    private static final float BEZEL_BOTTOM_L = 0.905f;
    private static final float DW_P = 720f, DH_P = 1584f;
    private static final float DW_L = 1584f, DH_L = 720f;
    private static final float[] SLOT_DESIGN_P = {43.2f, 106.1f, 676.8f, 528.1f};
    private static final float[] SLOT_DESIGN_L = {386.0f, 43.2f, 1198.0f, 585.1f};
    private static Activity sScreenResetFor;
    private static final RectF INVERSE_TMP = new RectF();

    /**
     * v32: 固定画布单系数映射，将设计slot映射到容器坐标后fit240x160反解vp。
     * 预写方向dx=dy=0，仅当前方向适用offset。
     */
    private static RectF inverseVp(int W, int H, boolean landscape, int mode) {
        if (mode == 2) return new RectF(0f, 0f, 1f, 1f);
        float[] sd = landscape ? SLOT_DESIGN_L : SLOT_DESIGN_P;
        float x = sd[0], y = sd[1], r = sd[2], b = sd[3];
        if (mode == 1) {
            float cx = (x + r) / 2f, cy = (y + b) / 2f;
            float hw = (r - x) * 0.61f, hh = (b - y) * 0.61f;
            x = cx - hw; r = cx + hw;
            y = cy - hh; b = cy + hh;
        }
        // 单系数映射
        float DW = landscape ? DW_L : DW_P;
        float DH = landscape ? DH_L : DH_P;
        float u = Math.min(W / DW, H / DH);
        float ox = (W - DW * u) / 2f;
        float oy = (H - DH * u) / 2f;
        // slot映射到容器坐标
        float sx = ox + x * u, sy = oy + y * u;
        float sr = ox + r * u, sb = oy + b * u;
        // fit 240x160
        float g = Math.min((sr - sx) / 240f, (sb - sy) / 160f);
        float gw = 240f * g, gh = 160f * g;
        float gcx = (sx + sr) / 2f, gcy = (sy + sb) / 2f;
        // 游戏矩形(无偏移)
        INVERSE_TMP.set(gcx - gw / 2f, gcy - gh / 2f, gcx + gw / 2f, gcy + gh / 2f);
        // 反解vp
        if (landscape) {
            float shortEff = H;
            float l = INVERSE_TMP.left / W, t = INVERSE_TMP.top / H;
            float rr = INVERSE_TMP.right / W, bb = t + INVERSE_TMP.height() / shortEff;
            return new RectF(l, t, rr, bb);
        } else {
            float shortEff = W;
            float l = INVERSE_TMP.left / W, t = INVERSE_TMP.top / H;
            float rr = l + INVERSE_TMP.width() / shortEff, bb = INVERSE_TMP.bottom / H;
            return new RectF(l, t, rr, bb);
        }
    }

    private ChinBar() {}

    static boolean shellActive(Context c) {
        SharedPreferences p = sp(c);
        return !p.getString("pad_fusion", "").isEmpty()
                || !p.getString("theme_bg", "").isEmpty();
    }

    /** 主题热重载后：下巴条几何/底色/画面档全部按新皮肤重排，不退游戏。 */
    public static void onLayoutHotReloaded(Activity activity) {
        try {
            Bar bar = currentBar;
            if (bar == null || bar.activity != activity) return;
            bar.refreshStripColor();
            layoutBar(activity, bar.root);
            int screen = sp(activity).getInt("chin_screen", 0);
            if (screen < 0 || screen > 2) screen = 0;
            bar.scheduleApplyScreen(screen);
            bar.refreshLabels();
            bar.refreshLoad();
        } catch (Throwable ignored) {}
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static Bar currentBar;

    public static void attach(final Activity activity) {
        if (!(activity instanceof EmulatorActivity)) return;
        PadBuiltin.refreshFusionBackgrounds(activity);
        try {
            final ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            decor.post(new Runnable() {
                @Override public void run() {
                    try { ensureBar(activity, decor); } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /** 星夜功能「画面档」入口：与下巴方向键长按同一状态。 */
    public static void cycleScreen(Activity activity) {
        int cur = sp(activity).getInt("chin_screen", 0);
        int next = (cur + 1) % 3;
        boolean ok = currentBar != null && currentBar.activity == activity
                && currentBar.applyScreen(next);
        if (ok) {
            sp(activity).edit().putInt("chin_screen", next).apply();
            currentBar.refreshLabels();
        }
        Toast.makeText(activity, "画面档：" + SCREEN_NAMES[next]
                + (ok ? "" : "（进游戏后生效）"), Toast.LENGTH_SHORT).show();
        if (!ok) sp(activity).edit().putInt("chin_screen", next).apply();
    }

    private static void ensureBar(final Activity activity, ViewGroup decor) {
        for (int i = 0; i < decor.getChildCount(); i++) {
            if (TAG.equals(decor.getChildAt(i).getTag())) {
                layoutBar(activity, decor.getChildAt(i));
                return;
            }
        }
        final Bar bar = new Bar(activity);
        currentBar = bar;
        bar.root.setTag(TAG);
        decor.addView(bar.root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        decor.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                if (r - l != or - ol || b - t != ob - ot) {
                    layoutBar(activity, bar.root);
                    // 方向/尺寸变化：背景按新容器尺寸重合成（缓存守卫），
                    // 变了走热重载换背景图；画面档 post+delayed 双跑排基座 post 之后
                    int screen = sp(activity).getInt("chin_screen", 0);
                    if (screen < 0 || screen > 2) screen = 0;
                    boolean bgChanged = false;
                    try { bgChanged = PadBuiltin.refreshFusionBackgrounds(activity); }
                    catch (Throwable ignored) {}
                    if (bgChanged) {
                        if (!PadBuiltin.hotReload(activity)) bar.scheduleApplyScreen(screen);
                    } else {
                        bar.scheduleApplyScreen(screen);
                    }
                    bar.refreshLoad();
                    bar.refreshLabels();
                }
            }
        });
        layoutBar(activity, bar.root);
        bar.refreshLoad();
        // v27：机身壳皮肤进入游戏即强制落槽（修旧布局矩形漂移/被拉伸盖掉）
        if (shellActive(activity)) {
            try {
                if (AppSettings.INSTANCE.isStretchToFit()) {
                    AppSettings.INSTANCE.setStretchToFit(false);
                    Toast.makeText(activity, "已关闭「拉伸以适合屏幕」，画面落入机身槽",
                            Toast.LENGTH_LONG).show();
                }
            } catch (Throwable ignored) {}
            if (sScreenResetFor != activity) {
                sScreenResetFor = activity;
                sp(activity).edit().putInt("chin_screen", 0).apply();
            }
            int screen = sp(activity).getInt("chin_screen", 0);
            if (screen < 0 || screen > 2) screen = 0;
            bar.scheduleApplyScreen(screen);
        }
        // 进入游戏即应用记住的调速档（默认1x不动作，避免干扰原速度键）
        int speed = sp(activity).getInt("chin_speed", 1);
        if (speed > 1) bar.applySpeed(speed, false);
    }

    /**
     * 取内容区（状态栏下方）在 decorView 坐标系中的 Rect。
     * 优先 getWindowVisibleDisplayFrame（含状态栏 inset），
     * 失败回退零偏移 + decor 全尺寸（条相对偏上，但不崩）。
     */
    private static Rect contentRect(Activity activity) {
        Rect out = new Rect();
        try {
            activity.getWindow().getDecorView()
                    .getWindowVisibleDisplayFrame(out);
        } catch (Throwable ignored) {
            // fallback: assume zero offset, full decor
            View decor = activity.getWindow().getDecorView();
            out.set(0, 0, decor.getWidth(), decor.getHeight());
        }
        return out;
    }

    // v31：统一坐标系。W,H=padContainer 内容尺寸，off=其在 decor 中的偏移。
    static View fieldView(Activity a, String name) {
        try {
            Field f = EmulatorActivity.class.getDeclaredField(name);
            f.setAccessible(true);
            Object v = f.get(a);
            return v instanceof View ? (View) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Rect rectInDecor(Activity a, View v) {
        if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0) return null;
        try {
            int[] loc = new int[2];
            int[] decorLoc = new int[2];
            v.getLocationInWindow(loc);
            a.getWindow().getDecorView().getLocationInWindow(decorLoc);
            int l = loc[0] - decorLoc[0];
            int t = loc[1] - decorLoc[1];
            return new Rect(l, t, l + v.getWidth(), t + v.getHeight());
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Rect containerRect(Activity a) {
        Rect r = rectInDecor(a, fieldView(a, "padContainer"));
        return r != null ? r : contentRect(a);
    }

    static String rectStr(Rect r) {
        return r == null ? "null"
                : r.left + "," + r.top + "," + r.right + "," + r.bottom;
    }

    /**
     * 下巴区定位：融合皮肤按内容区（状态栏下方）的 SLOT/BEZEL 分数定位，
     * 条落在 [游戏实际底, 黑框底] 区间内居中，与黑边重合不压画面；
     * 非融合贴底居中半透明。
     *
     * v28 修正：旧公式用 decor 全高 h 乘分数，但 SLOT/BEZEL 分数是相对
     * 内容区（viewport/background 也在内容区按分数定位）定义的，两套坐标
     * 差一个状态栏 inset，导致条顶偏上、压画面底部。
     * 现改为先用 contentRect 取内容区 top/height，再用分数乘 contentH。
     *
     * v28 第二轮：游戏画面是 3:2，比 viewport 高时居中会向下溢出，
     * 游戏实际底 = viewport 底 + 溢出量。条顶必须 >= 游戏实际底
     * （落槽零遮挡），条底 <= 黑框底；区间高 < 条高时钳制条高并锚定。
     */
    private static final float CANVAS_W_P = 720f;
    private static final float CANVAS_H_P = 1584f;
    private static final float CANVAS_W_L = 1584f;
    private static final float CANVAS_H_L = 720f;

    // chin 药丸区设计矩形（只定高度/纵位；mode0 宽度另取 bezel）
    private static final RectF CHIN_D_P = new RectF(72f, 542f, 648f, 596f);
    private static final RectF CHIN_D_L = new RectF(396f, 592f, 1188f, 646f);

    // 游戏槽设计矩形（mode1 放大基准）
    private static final RectF SLOT_D_P = new RectF(43.2f, 106.1f, 676.8f, 528.1f);
    private static final RectF SLOT_D_L = new RectF(386.0f, 43.2f, 1198.0f, 585.1f);

    // 黑框（bezel）设计左右边：mode0 strip 与黑框同宽同边
    private static final float BEZEL_X_P = 25.2f;
    private static final float BEZEL_R_P = 694.8f;
    private static final float BEZEL_X_L = 356.4f;
    private static final float BEZEL_R_L = 1227.6f;

    private static final float CHIN_DESIGN_H = 54f;   // 恒高 54*s
    private static final float ENLARGE_SCALE = 1.22f; // mode1 放大倍率

    private static float[] canvasFrame(Rect cr, boolean landscape) {
        float dw = landscape ? CANVAS_W_L : CANVAS_W_P;
        float dh = landscape ? CANVAS_H_L : CANVAS_H_P;
        float w = cr.width(), h = cr.height();
        float s = Math.min(w / dw, h / dh);
        float ox = cr.left + (w - dw * s) / 2f;
        float oy = cr.top + (h - dh * s) / 2f;
        return new float[]{s, ox, oy};
    }

    private static int floatChinTop(float gameBottomPx, int stripH,
                                    int contentBottomPx, int gapPx) {
        int top = Math.round(gameBottomPx) + gapPx;
        if (top + stripH > contentBottomPx) {
            top = contentBottomPx - stripH - gapPx;
        }
        return top;
    }

    private static String lastDebugKey;

    private static void layoutBar(Activity activity, View root) {
        try {
            int w = root.getWidth(), h = root.getHeight();
            if (w <= 0 || h <= 0) {
                root.post(new Runnable() {
                    @Override public void run() { layoutBar(activity, root); }
                });
                return;
            }

            View[] pills = new View[4];
            for (int i = 0; i < 4; i++) {
                pills[i] = root.findViewWithTag(TAG + "_pill" + i);
                if (pills[i] == null) return;
            }
            View undo = root.findViewWithTag(TAG + "_pill4");
            if (undo == null) return;

            boolean landscape = w > h;
            boolean fusion = shellActive(activity);
            int screen = sp(activity).getInt("chin_screen", 0);
            if (screen < 0 || screen > 2) screen = 0;

            Rect cr = containerRect(activity);
            Rect content = contentRect(activity);
            float s = 0f, ox = 0f, oy = 0f;
            if (fusion) {
                float[] frame = canvasFrame(cr, landscape);
                s = frame[0];
                ox = frame[1];
                oy = frame[2];
            }

            int[] lefts = new int[4];
            int[] tops = new int[4];
            int[] widths = new int[4];
            int[] heights = new int[4];

            if (fusion && screen == 0) {
                for (int i = 0; i < 4; i++) {
                    float xDesign, wDesign, yDesign;
                    if (landscape) {
                        xDesign = 396f + i * 204f;
                        wDesign = 180f;
                        yDesign = 615.55f;
                    } else {
                        xDesign = 72f + i * 148f;
                        wDesign = 132f;
                        yDesign = 567.05f;
                    }
                    float hDesign = 54f;
                    widths[i] = Math.round(wDesign * s);
                    heights[i] = Math.round(hDesign * s);
                    lefts[i] = Math.round(ox + xDesign * s);
                    tops[i] = Math.round(oy + yDesign * s);
                }
            } else if (fusion) {
                float gameBottomPx;
                float centerX;
                if (screen == 1) {
                    float slotL, slotT, slotR, slotB;
                    if (landscape) {
                        slotL = 386f;
                        slotT = 43.2f;
                        slotR = 1198f;
                        slotB = 585.1f;
                    } else {
                        slotL = 43.2f;
                        slotT = 106.1f;
                        slotR = 676.8f;
                        slotB = 528.1f;
                    }
                    float cx = (slotL + slotR) / 2f;
                    float cy = (slotT + slotB) / 2f;
                    float halfH = (slotB - slotT) / 2f * 1.22f;
                    gameBottomPx = oy + (cy + halfH) * s;
                    centerX = ox + cx * s;
                } else {
                    int contentW = cr.width();
                    int contentH = cr.height();
                    if (landscape) {
                        gameBottomPx = cr.bottom;
                    } else {
                        float gw = contentW;
                        float gh = gw * 2f / 3f;
                        gameBottomPx = cr.top + (contentH + gh) / 2f;
                    }
                    centerX = cr.left + contentW / 2f;
                }

                float clusterWf = (landscape ? 792f : 576f) * s;
                float gapf = (landscape ? 24f : 16f) * s;
                int clusterW = Math.round(clusterWf);
                int clusterH = Math.round(54f * s);
                int gap = Math.round(gapf);
                int available = clusterW - 3 * gap;
                int pillW = Math.max(0, available / 4);
                int rem = Math.max(0, available % 4);
                int clusterLeft = Math.round(centerX - clusterWf / 2f);
                int clusterTop = Math.round(floatChinTop(gameBottomPx, clusterH, cr.bottom, dp(activity, 4)));
                int x = clusterLeft;
                for (int i = 0; i < 4; i++) {
                    int width = pillW + (i < rem ? 1 : 0);
                    lefts[i] = x;
                    x += width + gap;
                    tops[i] = clusterTop;
                    widths[i] = width;
                    heights[i] = clusterH;
                }
            } else {
                int totalW = Math.round(w * (landscape ? 0.46f : 0.84f));
                int barH = dp(activity, 30);
                int bottom = dp(activity, 6);
                int leftOffset = (w - totalW) / 2;
                int top = h - bottom - barH;
                int pillW = Math.max(0, totalW / 4);
                int rem = Math.max(0, totalW % 4);
                int x = leftOffset;
                for (int i = 0; i < 4; i++) {
                    int width = pillW + (i < rem ? 1 : 0);
                    lefts[i] = x;
                    x += width;
                    tops[i] = top;
                    widths[i] = width;
                    heights[i] = barH;
                }
            }

            for (int i = 0; i < 4; i++) {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(widths[i], heights[i]);
                lp.gravity = Gravity.TOP | Gravity.LEFT;
                lp.leftMargin = lefts[i];
                lp.topMargin = tops[i];
                lp.rightMargin = 0;
                lp.bottomMargin = 0;
                pills[i].setLayoutParams(lp);
            }

            FrameLayout.LayoutParams undoLp = new FrameLayout.LayoutParams(widths[0], heights[0]);
            undoLp.gravity = Gravity.TOP | Gravity.LEFT;
            undoLp.leftMargin = lefts[0];
            undoLp.topMargin = tops[0];
            undoLp.rightMargin = 0;
            undoLp.bottomMargin = 0;
            undo.setLayoutParams(undoLp);

            int versionCode = 0;
            try {
                PackageInfo pi = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
                versionCode = pi.versionCode;
            } catch (Throwable ignored) {}

            SharedPreferences p = sp(activity);
            int calibW = p.getInt("calib_w", -1);
            int calibH = p.getInt("calib_h", -1);
            int calibV = p.getInt("calib_version", -1);
            if (calibW != cr.width() || calibH != cr.height() || calibV != versionCode) {
                p.edit()
                        .putInt("calib_w", cr.width())
                        .putInt("calib_h", cr.height())
                        .putFloat("calib_u", s)
                        .putFloat("calib_ox", ox - cr.left)
                        .putFloat("calib_oy", oy - cr.top)
                        .putInt("calib_version", versionCode)
                        .apply();
            }

            float density = activity.getResources().getDisplayMetrics().density;
            StringBuilder sb = new StringBuilder();
            sb.append("rootWxH=").append(w).append('x').append(h)
                    .append(" container=").append(rectStr(cr))
                    .append(" content=").append(rectStr(content))
                    .append(" pad=").append(rectStr(rectInDecor(activity, fieldView(activity, "gamePadView"))))
                    .append(" retro=").append(rectStr(rectInDecor(activity, fieldView(activity, "retroView"))))
                    .append(" gameContainer=").append(rectStr(rectInDecor(activity, fieldView(activity, "gameContainer"))))
                    .append(" density=").append(density)
                    .append(" landscape=").append(landscape)
                    .append(" fusion=").append(fusion)
                    .append(" screen=").append(screen)
                    .append(" s=").append(s)
                    .append(" ox=").append(ox)
                    .append(" oy=").append(oy);
            for (int i = 0; i < 4; i++) {
                sb.append(" p").append(i).append('=').append(lefts[i]).append(',').append(tops[i]).append(',').append(widths[i]).append(',').append(heights[i]);
            }

            float slotL, slotT, slotR, slotB;
            if (landscape) {
                slotL = 386f;
                slotT = 43.2f;
                slotR = 1198f;
                slotB = 585.1f;
            } else {
                slotL = 43.2f;
                slotT = 106.1f;
                slotR = 676.8f;
                slotB = 528.1f;
            }
            sb.append(" slot=").append(Math.round(ox + slotL * s)).append(',')
                    .append(Math.round(oy + slotT * s)).append(',')
                    .append(Math.round(ox + slotR * s)).append(',')
                    .append(Math.round(oy + slotB * s));

            float bezelTop, bezelBottom;
            if (landscape) {
                bezelTop = 585.1f;
                bezelBottom = 700f;
            } else {
                bezelTop = 528.1f;
                bezelBottom = 660f;
            }
            sb.append(" bezel=").append(Math.round(oy + bezelTop * s)).append(',')
                    .append(Math.round(oy + bezelBottom * s));

            String line = sb.toString();
            if (!line.equals(lastDebugKey)) {
                lastDebugKey = line;
                Log.i(TAG, line);
            }

            if (root instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) root;
                if (p.getInt("chin_debug", 0) == 1) {
                    TextView debug = (TextView) vg.findViewWithTag(TAG + "_debug");
                    if (debug == null) {
                        debug = new TextView(activity);
                        debug.setTag(TAG + "_debug");
                        debug.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
                        debug.setTextColor(0xFFFFFFFF);
                        debug.setBackgroundColor(0x66000000);
                        debug.setClickable(false);
                        debug.setFocusable(false);
                        debug.setLongClickable(false);
                        debug.setPadding(dp(activity, 2), dp(activity, 1), dp(activity, 2), dp(activity, 1));
                        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        dlp.gravity = Gravity.TOP | Gravity.LEFT;
                        dlp.leftMargin = dp(activity, 2);
                        dlp.topMargin = dp(activity, 2);
                        vg.addView(debug, dlp);
                    }
                    debug.setText(line);
                } else {
                    View debug = vg.findViewWithTag(TAG + "_debug");
                    if (debug != null) vg.removeView(debug);
                }
            }
        } catch (Throwable ignored) {}
    }

    public static void toggleDebug(Activity activity) {
        try {
            SharedPreferences p = sp(activity);
            int v = p.getInt("chin_debug", 0);
            p.edit().putInt("chin_debug", v == 1 ? 0 : 1).apply();
            Toast.makeText(activity, v == 1 ? "Chin debug off" : "Chin debug on", Toast.LENGTH_SHORT).show();
            if (currentBar != null) layoutBar(activity, currentBar.root);
        } catch (Throwable ignored) {}
    }

    public static void recalibrate(Activity activity) {
        try {
            SharedPreferences p = sp(activity);
            p.edit()
                    .remove("calib_w")
                    .remove("calib_h")
                    .remove("calib_u")
                    .remove("calib_ox")
                    .remove("calib_oy")
                    .remove("calib_version")
                    .apply();
            Toast.makeText(activity, "Chin recalibrated", Toast.LENGTH_SHORT).show();
            if (currentBar != null) layoutBar(activity, currentBar.root);
        } catch (Throwable ignored) {}
    }

    private static void vibrate(Context c, long ms) {
        try {
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(ms,
                        VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(ms);
            }
        } catch (Throwable ignored) {}
    }

    private static final class Bar {
        final Activity activity;
        final EmulatorActivity emu;
        final FrameLayout root;
        final LinearLayout strip;
        final GradientDrawable stripBg;
        final TextView savePill, speedPill, screenPill, loadPill, undoPill;
        byte[] undoBytes;
        final Handler handler = new Handler(Looper.getMainLooper());
        RectF origViewportP, origViewportL;
        boolean loadEnabled = true;

        Bar(Activity a) {
            activity = a;
            emu = (EmulatorActivity) a;
            root = new FrameLayout(a);
            root.setClickable(false);
            root.setFocusable(false);
            strip = new LinearLayout(a);
            strip.setTag(TAG + "_strip");
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setGravity(Gravity.CENTER);
            // strip 底色与黑框同色、无圆角无描边无阴影，像边框一部分
            stripBg = new GradientDrawable();
            strip.setBackground(stripBg);
            refreshStripColor();
            strip.setPadding(dp(a, 4), dp(a, 3), dp(a, 4), dp(a, 3));
            root.addView(strip);
            savePill = pill();
            speedPill = pill();
            screenPill = pill();
            loadPill = pill();
            undoPill = pill();
            undoPill.setVisibility(View.GONE);
            strip.setVisibility(View.GONE);
            savePill.setTag(TAG + "_pill0");
            speedPill.setTag(TAG + "_pill1");
            screenPill.setTag(TAG + "_pill2");
            loadPill.setTag(TAG + "_pill3");
            undoPill.setTag(TAG + "_pill4");
            root.addView(savePill);
            root.addView(speedPill);
            root.addView(screenPill);
            root.addView(loadPill);
            root.addView(undoPill);
            bind();
            refreshLabels();
        }

        void refreshStripColor() {
            try {
                SharedPreferences p = sp(activity);
                int color;
                if (!p.getString("theme_bg", "").isEmpty()) color = 0xFF2A2738;
                else if ("black".equals(p.getString("pad_fusion", ""))) color = 0xFF12121A;
                else color = 0xFF2E2A3E;
                stripBg.setColor(color);
            } catch (Throwable ignored) {}
        }

        private LinearLayout.LayoutParams weightLp() {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lp.leftMargin = dp(activity, 2);
            lp.rightMargin = dp(activity, 2);
            lp.topMargin = 0;
            lp.bottomMargin = 0;
            return lp;
        }

        private TextView pill() {
            TextView t = new TextView(activity);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setSingleLine(true);
            t.setClickable(true);
            t.setFocusable(false);
            // 按下下移+纵缩13%，松手恢复（参照药丸动态量级）
            t.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View v, MotionEvent e) {
                    if (e.getAction() == MotionEvent.ACTION_DOWN) {
                        v.setScaleY(0.87f);
                        v.setScaleX(0.975f);
                        v.setTranslationY(dp(activity, 1.5f));
                    } else if (e.getAction() == MotionEvent.ACTION_UP
                            || e.getAction() == MotionEvent.ACTION_CANCEL) {
                        v.setScaleY(1f);
                        v.setScaleX(1f);
                        v.setTranslationY(0f);
                    }
                    return false;
                }
            });
            return t;
        }

        private GradientDrawable bg(int color) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(color);
            g.setCornerRadius(dp(activity, 12));
            return g;
        }

        private int slot() {
            int s = sp(activity).getInt("chin_slot", 1);
            return (s < 0 || s > 4) ? 1 : s;
        }

        private void refreshLabels() {
            int slot = slot();
            int speed = sp(activity).getInt("chin_speed", 1);
            int screen = sp(activity).getInt("chin_screen", 0);
            if (screen < 0 || screen > 2) screen = 0;
            savePill.setText("保存" + SLOT_NAMES[slot]);
            speedPill.setText("» " + speed + "×");
            boolean land = activity.getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            int dirPref = sp(activity).getInt("chin_dir", -1);
            boolean showLand = dirPref >= 0 ? dirPref == 0 : land;
            screenPill.setText(showLand ? "⇄ 横屏" : "⇄ 竖屏");
            loadPill.setText("读取" + SLOT_NAMES[slot]);
            undoPill.setText("撤销");
            savePill.setBackground(bg(0xE62C2C54));
            savePill.setTextColor(0xFFF2F0FF);
            speedPill.setBackground(bg(speed > 1 ? 0xE6FF7A59 : 0xE62C2C54));
            speedPill.setTextColor(speed > 1 ? 0xFF1B1B3A : 0xFFF2F0FF);
            screenPill.setBackground(bg(screen > 0 ? 0xE64A4A8A : 0xE62C2C54));
            screenPill.setTextColor(0xFFF2F0FF);
            loadPill.setBackground(bg(loadEnabled ? 0xE62C2C54 : 0x993A3A55));
            loadPill.setTextColor(loadEnabled ? 0xFFF2F0FF : 0xFF8A88A8);
            undoPill.setBackground(bg(0xE6FF7A59));
            undoPill.setTextColor(0xFF1B1B3A);
        }

        void refreshLoad() {
            try {
                String name = gameName();
                loadEnabled = name != null
                        && SaveSlotUtils.loadLocalSaveSlot(name, slot()) != null;
            } catch (Throwable t) {
                loadEnabled = false;
            }
            refreshLabels();
        }

        private String gameName() {
            try {
                return emu.getGameFileName() == null
                        ? null : emu.getGameFileName().getName();
            } catch (Throwable t) {
                return null;
            }
        }

        private void bind() {
            savePill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { doSave(); }
            });
            savePill.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { chooseSlot(); return true; }
            });
            loadPill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { doLoad(); }
            });
            loadPill.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { chooseSlot(); return true; }
            });
            speedPill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int cur = sp(activity).getInt("chin_speed", 1);
                    int next = SPEEDS[0];
                    for (int i = 0; i < SPEEDS.length; i++) {
                        if (SPEEDS[i] == cur) next = SPEEDS[(i + 1) % SPEEDS.length];
                    }
                    applySpeed(next, true);
                }
            });
            screenPill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean land = activity.getResources().getConfiguration().orientation
                            == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
                    // 基座 GameScreenOrientation: LANDSCAPE=0 PORTRAIT=1。
                    // 必须同步写 AppSettings，否则松手时 onPadTouchStateChanged
                    // 会把方向恢复成设置值（AUTO=传感器），切换被吞。
                    int dirPref = sp(activity).getInt("chin_dir", -1);
                    boolean curLand = dirPref >= 0 ? dirPref == 0 : land;
                    final int target = curLand ? 1 : 0;
                    sp(activity).edit().putInt("chin_dir", target).apply();
                    try {
                        Class<?> settingsCls = Class.forName(
                                "com.poketools.gba.emulator.settings.AppSettings");
                        Object settings = settingsCls.getField("INSTANCE").get(null);
                        Class<?> enumCls = Class.forName(
                                "com.poketools.gba.emulator.bean.GameScreenOrientation");
                        Object enumVal = enumCls.getField(curLand ? "PORTRAIT" : "LANDSCAPE").get(null);
                        settingsCls.getMethod("setGameScreenOrientation", enumCls)
                                .invoke(settings, enumVal);
                    } catch (Throwable ignored) {}
                    activity.setRequestedOrientation(target);
                    vibrate(activity, 18);
                    root.postDelayed(new Runnable() {
                        @Override public void run() {
                            activity.setRequestedOrientation(target);
                            refreshLabels();
                        }
                    }, 600);
                }
            });
            screenPill.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    int cur = sp(activity).getInt("chin_screen", 0);
                    int next = (cur + 1) % 3;
                    if (applyScreen(next)) {
                        sp(activity).edit().putInt("chin_screen", next).apply();
                        vibrate(activity, 18);
                        Toast.makeText(activity, "画面档：" + SCREEN_NAMES[next],
                                Toast.LENGTH_SHORT).show();
                    }
                    refreshLabels();
                    return true;
                }
            });
            undoPill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (undoBytes != null) {
                        try { emu.unserializeState(undoBytes); } catch (Throwable ignored) {}
                        undoBytes = null;
                        undoPill.setVisibility(View.GONE);
                        vibrate(activity, 18);
                        Toast.makeText(activity, "已撤销读取", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        void applySpeed(int speed, boolean feedback) {
            boolean ok = false;
            try { ok = emu.setFastForwardSpeed((float) speed); } catch (Throwable ignored) {}
            sp(activity).edit().putInt("chin_speed", speed).apply();
            refreshLabels();
            if (feedback) {
                vibrate(activity, 18);
                if (!ok) {
                    Toast.makeText(activity, "调速未生效（游戏未就绪？）",
                            Toast.LENGTH_SHORT).show();
                }
            }
        }

        private void chooseSlot() {
            vibrate(activity, 18);
            new AlertDialog.Builder(activity)
                    .setTitle("选择存档槽（保存/读取共用）")
                    .setSingleChoiceItems(SLOT_NAMES, slot(),
                            new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int which) {
                                    sp(activity).edit().putInt("chin_slot", which).apply();
                                    d.dismiss();
                                    refreshLoad();
                                }
                            })
                    .setNegativeButton("取消", null)
                    .show();
        }

        private void doSave() {
            try {
                String name = gameName();
                if (name == null) throw new IllegalStateException("游戏未就绪");
                ScreenshotInfo shot = emu.screenshot();
                if (shot == null || shot.getPixels() == null
                        || shot.getPixels().length == 0) {
                    // 截图为空时用黑图兜底，否则原版 saveGameState 直接拒存
                    shot = new ScreenshotInfo(new byte[240 * 160 * 2],
                            240, 160, 512, 240);
                }
                byte[] data = emu.serializeState();
                if (data == null || data.length == 0) {
                    vibrate(activity, 60);
                    Toast.makeText(activity, "保存失败（游戏未就绪）",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                boolean ok = SaveSlotUtils.saveGameState(
                        name, slot(), shot, data);
                vibrate(activity, ok ? 25 : 60);
                Toast.makeText(activity, ok
                        ? "已保存到槽 " + SLOT_NAMES[slot()]
                        : "保存失败", Toast.LENGTH_SHORT).show();
                refreshLoad();
            } catch (Throwable t) {
                vibrate(activity, 60);
                Toast.makeText(activity, "保存失败：" + t.getClass().getSimpleName(),
                        Toast.LENGTH_SHORT).show();
            }
        }

        private void doLoad() {
            try {
                String name = gameName();
                SaveSlot s = name == null ? null
                        : SaveSlotUtils.loadLocalSaveSlot(name, slot());
                if (s == null || s.file == null) {
                    loadEnabled = false;
                    refreshLabels();
                    vibrate(activity, 60);
                    Toast.makeText(activity, "槽 " + SLOT_NAMES[slot()] + " 是空的，长按选槽",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                byte[] data = SaveSlotUtils.loadGameStateBytes(s.file);
                if (data == null) throw new IllegalStateException("存档读取为空");
                try { undoBytes = emu.serializeState(); } catch (Throwable ignored) {}
                emu.unserializeState(data);
                vibrate(activity, 25);
                Toast.makeText(activity, "已读取槽 " + SLOT_NAMES[slot()],
                        Toast.LENGTH_SHORT).show();
                if (undoBytes != null) {
                    undoPill.setVisibility(View.VISIBLE);
                    handler.removeCallbacksAndMessages(null);
                    handler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (activity.isFinishing()) return;
                            undoPill.setVisibility(View.GONE);
                            undoBytes = null;
                        }
                    }, 8000);
                }
                refreshLoad();
            } catch (Throwable t) {
                vibrate(activity, 60);
                Toast.makeText(activity, "读取失败：" + t.getClass().getSimpleName(),
                        Toast.LENGTH_SHORT).show();
            }
        }

        /** 画面三档：改运行时 viewport，不写 layout.json。 */
        boolean applyScreen(int mode) {
            return applyScreen(mode, true);
        }

        /** v32：延迟链 0/160/700/1800/3200ms，防基座异步重读 layout.json 覆盖 vp，加3200防慢旋转，幂等。 */
        void scheduleApplyScreen(final int mode) {
            long[] delays = {0L, 160L, 700L, 1800L, 3200L};
            for (final long d : delays) {
                Runnable r = new Runnable() {
                    @Override public void run() { applyScreen(mode); }
                };
                if (d == 0L) root.post(r);
                else root.postDelayed(r, d);
            }
        }

        private boolean applyScreen(int mode, boolean allowRetry) {
            RectF vpRef = null;
            RectF backup = null;
            int w = -1, h = -1, shortEff = -1;
            try {
                Field f = EmulatorActivity.class.getDeclaredField("virtualGamePadConfigs");
                f.setAccessible(true);
                LocalPadConfig cfg = (LocalPadConfig) f.get(emu);
                if (cfg == null) return false;
                View pad = fieldView(activity, "gamePadView");
                if (pad == null) pad = findPadView(root);
                View container = fieldView(activity, "padContainer");
                View retro = fieldView(activity, "retroView");
                // v31：W,H = padContainer 内容尺寸（inset 只扣一次），不用 decor 全尺寸
                w = container != null && container.getWidth() > 0
                        ? container.getWidth()
                        : (pad != null ? pad.getWidth() : root.getWidth());
                h = container != null && container.getHeight() > 0
                        ? container.getHeight()
                        : (pad != null ? pad.getHeight() : root.getHeight());
                if (w <= 0 || h <= 0) {
                    if (allowRetry) {
                        final int retryMode = mode;
                        root.post(new Runnable() {
                            @Override public void run() { applyScreen(retryMode, false); }
                        });
                    }
                    return false;
                }
                boolean landscape = w > h;
                shortEff = landscape ? h : w;
                RectF vp = landscape ? cfg.landscapeViewport : cfg.portraitViewport;
                if (landscape && origViewportL == null) origViewportL = new RectF(vp);
                if (!landscape && origViewportP == null) origViewportP = new RectF(vp);
                RectF orig = landscape ? origViewportL : origViewportP;
                vpRef = vp;
                backup = new RectF(vp);
                boolean shell = shellActive(activity);
                RectF slot = null, game = null;
                int dx = 0, dy = 0;
                if (shell) {
                    // 锁死 initial，short_eff = 当前短边，消除历史最大面积缓存影响
                    if (pad != null) {
                        try {
                            Method mSet = pad.getClass().getMethod(
                                    "setInitialViewSize", int.class, int.class);
                            mSet.setAccessible(true);
                            mSet.invoke(pad, w, h);
                        } catch (Throwable t) {
                            Log.e(TAG, "v31 setInitialViewSize fail W=" + w + " H=" + h, t);
                        }
                    }
                }
                if (!shell) {
                    if (mode == 0) {
                        vp.set(orig);
                    } else if (mode == 2) {
                        vp.set(0f, 0f, 1f, 1f);
                    } else {
                        float cx = orig.centerX(), cy = orig.centerY();
                        float hw = orig.width() * 0.61f, hh = orig.height() * 0.61f;
                        vp.set(Math.max(0f, cx - hw), Math.max(0f, cy - hh),
                                Math.min(1f, cx + hw), Math.min(1f, cy + hh));
                    }
                } else if (mode == 2) {
                    vp.set(0f, 0f, 1f, 1f);
                } else {
                    float[] cv = canvas(w, h, landscape);
                    float u = cv[0], ox = cv[1], oy = cv[2];
                    float[] sd = landscape ? SLOT_DESIGN_L : SLOT_DESIGN_P;
                    float x = sd[0], y = sd[1], r = sd[2], b = sd[3];
                    if (mode == 1) {
                        float cx = (x + r) / 2f, cy = (y + b) / 2f;
                        float hw = (r - x) * 0.61f, hh = (b - y) * 0.61f;
                        x = cx - hw; r = cx + hw;
                        y = cy - hh; b = cy + hh;
                    }
                    slot = new RectF(ox + x * u, oy + y * u, ox + r * u, oy + b * u);
                    float g = Math.min(slot.width() / 240f, slot.height() / 160f);
                    float gw = 240f * g, gh = 160f * g;
                    game = new RectF(slot.centerX() - gw / 2f, slot.centerY() - gh / 2f,
                            slot.centerX() + gw / 2f, slot.centerY() + gh / 2f);
                    // scene 原点在 retroView：减其相对 padContainer 的偏移
                    Rect cr2 = rectInDecor(activity, container);
                    Rect rr = rectInDecor(activity, retro);
                    if (cr2 != null && rr != null) {
                        dx = rr.left - cr2.left;
                        dy = rr.top - cr2.top;
                        game.offset(-dx, -dy);
                    }
                    // 反解基座 createVideoSceneRect（横只用 top/height/centerX，竖只用 left/width/centerY）
                    if (landscape) {
                        vp.set(game.left / w, game.top / h, game.right / w,
                                game.top / h + game.height() / shortEff);
                    } else {
                        vp.set(game.left / w, game.top / h,
                                game.left / w + game.width() / shortEff, game.bottom / h);
                    }
                }
                if (shell) {
                    // v32: 双方向预写，当前与另一方向均走inverseVp保证公式一致
                    try {
                        File dir = PadLayoutKit.currentDir();
                        JSONObject json = PadLayoutKit.readJson(dir);
                        if (json != null) {
                            JSONArray cur = new JSONArray();
                            cur.put((double) vp.left);
                            cur.put((double) vp.top);
                            cur.put((double) vp.right);
                            cur.put((double) vp.bottom);
                            json.put(landscape ? "landscapeViewport" : "portraitViewport", cur);

                            // 另一方向：交换W/H，dx=dy=0
                            int otherW = landscape ? h : w;
                            int otherH = landscape ? w : h;
                            RectF otherVp = inverseVp(otherW, otherH, !landscape, mode);
                            JSONArray oth = new JSONArray();
                            oth.put((double) otherVp.left);
                            oth.put((double) otherVp.top);
                            oth.put((double) otherVp.right);
                            oth.put((double) otherVp.bottom);
                            json.put(landscape ? "portraitViewport" : "landscapeViewport", oth);
                            PadLayoutKit.writeJson(dir, json);
                        }
                    } catch (Throwable t) {
                        Log.e(TAG, "v32 persist vp fail", t);
                    }
                }
                Method m = EmulatorActivity.class.getDeclaredMethod(
                        "updateGameViewport", int.class, int.class);
                m.setAccessible(true);
                m.invoke(emu, w, h);
                if (pad != null) pad.invalidate();
                String initial = "null";
                if (pad != null) {
                    try {
                        Method mGet = pad.getClass().getMethod("getInitialViewSize");
                        mGet.setAccessible(true);
                        Object o = mGet.invoke(pad);
                        if (o instanceof Size) {
                            Size sz = (Size) o;
                            initial = sz.getWidth() + "x" + sz.getHeight();
                        } else if (o != null) initial = String.valueOf(o);
                    } catch (Throwable ignored) {}
                }
                Log.i(TAG, "v31 mode=" + mode + " W=" + w + " H=" + h
                        + " container=" + rectStr(rectInDecor(activity, container))
                        + " pad=" + rectStr(rectInDecor(activity, pad))
                        + " retro=" + rectStr(rectInDecor(activity, retro))
                        + " gameContainer=" + rectStr(rectInDecor(activity,
                                fieldView(activity, "gameContainer")))
                        + " content=" + rectStr(contentRect(activity))
                        + " vp=" + vp.left + "," + vp.top + "," + vp.right + "," + vp.bottom
                        + " short=" + shortEff + " initial=" + initial
                        + " slot=" + slot + " G=" + game + " d=" + dx + "," + dy);
                return true;
            } catch (Throwable t) {
                Log.e(TAG, "v31 applyScreen fail mode=" + mode + " W=" + w + " H=" + h
                        + " short=" + shortEff + " vp=" + vpRef, t);
                if (vpRef != null && backup != null) vpRef.set(backup);
                Toast.makeText(activity, "画面切换失败：" + t.getClass().getSimpleName(),
                        Toast.LENGTH_SHORT).show();
                return false;
            }
        }

        private float[] canvas(float w, float h, boolean landscape) {
            float dw = landscape ? DW_L : DW_P;
            float dh = landscape ? DH_L : DH_P;
            float s = Math.min(w / dw, h / dh);
            return new float[]{s, (w - dw * s) / 2f, (h - dh * s) / 2f};
        }

        private float[] initialViewSize(View pad, int w, int h) {
            try {
                if (pad != null) {
                    Method m = pad.getClass().getMethod("getInitialViewSize");
                    m.setAccessible(true);
                    Object r = m.invoke(pad);
                    if (r instanceof Size) {
                        Size sz = (Size) r;
                        if (sz.getWidth() > 0 && sz.getHeight() > 0)
                            return new float[]{sz.getWidth(), sz.getHeight()};
                    } else if (r instanceof Point) {
                        Point p = (Point) r;
                        if (p.x > 0 && p.y > 0) return new float[]{p.x, p.y};
                    } else if (r instanceof int[]) {
                        int[] a = (int[]) r;
                        if (a.length >= 2 && a[0] > 0 && a[1] > 0)
                            return new float[]{a[0], a[1]};
                    } else if (r instanceof Rect) {
                        Rect rc = (Rect) r;
                        if (rc.width() > 0 && rc.height() > 0)
                            return new float[]{rc.width(), rc.height()};
                    }
                }
            } catch (Throwable ignored) {}
            return new float[]{w, h};
        }

        private View findPadView(View v) {
            View pad = fieldView(activity, "gamePadView");
            if (pad != null) return pad;
            // 回退：搜 decor 子树（旧版搜下巴 overlay 永远找不到 pad）
            View decor = activity.getWindow().getDecorView();
            return searchPad(decor);
        }

        private View searchPad(View v) {
            if (v == null) return null;
            if (v.getClass().getSimpleName().contains("GamePadView")) return v;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View r = searchPad(g.getChildAt(i));
                    if (r != null) return r;
                }
            }
            return null;
        }

    }
}
