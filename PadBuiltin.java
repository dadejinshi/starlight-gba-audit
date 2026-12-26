package com.poketools.gba.emulator.gamelib;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.DisplayMetrics;
import android.widget.Toast;

import com.poketools.gba.emulator.activity.EmulatorActivity;
import com.poketools.gba.emulator.settings.AppSettings;
import com.poketools.gba.emulator.widget.PadKeyType;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * v19 内置按键样式 / 内置背景：两个入口（smali 转发到这里）——
 * 按键编辑菜单新增两项直达 showStyle/showBackground；游戏内原版一级菜单
 * 新增「星夜功能」一项进 showFeatures（样式/背景/按键2.5D仿真开关）。
 *
 * 应用方式与 Pad25d.apply 一致：复制当前布局到新目录、改 icons 或背景、
 * 切到新布局（setLayoutConfigName + PadStyle.noteLayoutChanged），几何与映射不动。
 * 从编辑菜单进来时成功后 finish 编辑 Activity，防止编辑器保存时把新布局
 * 覆盖回旧内容；从游戏内「星夜功能」进来时宿主是游戏 Activity，只 Toast
 * 不 finish（否则关游戏）。失败一律只 Toast 原因、不 finish。
 *
 * 素材（构建时注入 assets）：
 *   pads_25d2/、pads_pizza/ 各 29 张（文件名与 pads25d 一致）
 *   bgs/bg_star.png、bgs/bg_gray.png、bgs/bg_black.png
 * 极简描边复用既有 assets/pads_orig/。
 */
public final class PadBuiltin {
    private static final String PREF = "gamelib_pref";
    private static final String KEY_STYLE = "pad_style";
    private static final String KEY_BG = "pad_bg";
    private static final String KEY_25D_ON = "pad_25d_on"; // 与 Pad25d 共用，保持设置开关同步

    private static final String[] STYLE_LABELS = {"实体2.5D加强", "披萨风", "极简描边"};
    private static final String[] STYLE_IDS = {"pads_25d2", "pads_pizza", "pads_orig"};
    private static final String[] STYLE_DIRS = {"pad_25d2", "pad_pizza", "pad_orig"};

    // v20：仿真实体机背景（竖+横成套）排前面，旧纯色保留
    private static final String[] BG_LABELS = {"仿真灰紫掌机", "仿真星夜黑掌机", "星夜", "掌机灰", "纯黑", "无背景"};
    private static final String[] BG_IDS = {"bg_shell_gray", "bg_shell_black", "bg_star", "bg_gray", "bg_black", "none"};
    private static final String[] BG_LAND = {"bg_shell_gray_land", "bg_shell_black_land", null, null, null, null};

    // v24 融合套装去凹槽化：背景只画机身/屏幕槽，按键自带2.5D直接贴机身，
    // 无托盘双轮廓。矩形比=新图标画布比（direction/menu 1.0、ba 480x200=2.4、
    // l/r 320x160=2.0、select_start 440x110=4.0）；换算用基座360设计宽单位
    // S=density*smallestScreenWidthDp/360。几何分数与 make_fusion_v24.py 一致；
    // 锚点选离键最近边/中心抗比例误差。
    // v25：AB斜排/圆盘十字只做融合样式选项（下标2/3），不改默认（0/1平排四瓣）
    private static final String[] FUSION_LABELS = {"融合套装·经典灰紫", "融合套装·星夜黑",
            "融合·斜排圆盘（灰紫）", "融合·斜排圆盘（星夜黑）"};
    private static final String[] FUSION_IDS = {"gray", "black", "gray", "black"};
    // 斜排几何（照学习文档§4量级折算本机分数）：A高B低45°斜排、AB等径正圆、
    // 十字整圆盘同原矩形。竖AB圆径0.184宽、横0.074宽（约171/151px）。
    private static final String[][] FUSION_GEO_P_OBLIQUE = {
            {"L", "LEFT|CENTER", "0.0350", "0.4300", "0.3441", "0.0781"},
            {"R", "RIGHT|CENTER", "0.6209", "0.4300", "0.3441", "0.0781"},
            {"MENU", "CENTER|CENTER", "0.4140", "0.4300", "0.1720", "0.0781"},
            {"DIRECTION", "LEFT|CENTER", "0.0350", "0.5750", "0.4731", "0.2148"},
            {"A", "RIGHT|CENTER", "0.7280", "0.5730", "0.1840", "0.0836"},
            {"B", "RIGHT|CENTER", "0.5430", "0.6530", "0.1840", "0.0836"},
            {"SELECT_START", "CENTER|BOTTOM", "0.2634", "0.8600", "0.4731", "0.0537"},
    };
    private static final String[][] FUSION_GEO_L_OBLIQUE = {
            {"L", "LEFT|TOP", "0.0350", "0.0538", "0.1465", "0.1613"},
            {"R", "RIGHT|TOP", "0.8185", "0.0538", "0.1465", "0.1613"},
            {"DIRECTION", "LEFT|CENTER", "0.0350", "0.3355", "0.1855", "0.4086"},
            {"A", "RIGHT|CENTER", "0.8680", "0.3890", "0.0740", "0.1620"},
            {"B", "RIGHT|CENTER", "0.7780", "0.5190", "0.0740", "0.1620"},
            {"SELECT_START", "LEFT|BOTTOM", "0.0350", "0.8039", "0.1855", "0.1022"},
            {"MENU", "RIGHT|BOTTOM", "0.8551", "0.8039", "0.0464", "0.1022"},
    };
    // {type, baseLine, fx, fy, fw, fh}
    private static final String[][] FUSION_GEO_P = {
            {"L", "LEFT|CENTER", "0.0350", "0.4300", "0.3441", "0.0781"},
            {"R", "RIGHT|CENTER", "0.6209", "0.4300", "0.3441", "0.0781"},
            {"MENU", "CENTER|CENTER", "0.4140", "0.4300", "0.1720", "0.0781"},
            {"DIRECTION", "LEFT|CENTER", "0.0350", "0.5750", "0.4731", "0.2148"},
            {"BA_HORIZONTALLY", "RIGHT|CENTER", "0.4983", "0.6351", "0.5000", "0.0946"},
            {"SELECT_START", "CENTER|BOTTOM", "0.2634", "0.8600", "0.4731", "0.0537"},
    };
    private static final String[][] FUSION_GEO_L = {
            {"L", "LEFT|TOP", "0.0350", "0.0538", "0.1465", "0.1613"},
            {"R", "RIGHT|TOP", "0.8185", "0.0538", "0.1465", "0.1613"},
            {"DIRECTION", "LEFT|CENTER", "0.0350", "0.3355", "0.1855", "0.4086"},
            {"BA_HORIZONTALLY", "RIGHT|CENTER", "0.7783", "0.4484", "0.2000", "0.1837"},
            {"SELECT_START", "LEFT|BOTTOM", "0.0350", "0.8039", "0.1855", "0.1022"},
            {"MENU", "RIGHT|BOTTOM", "0.8551", "0.8039", "0.0464", "0.1022"},
    };
    // 机身屏幕槽分数 [l,t,r,b]：画面默认缩进槽内（披萨式默认偏小），
    // 只写默认值不锁死，用户可在布局编辑页拖/缩放画面改大。
    private static final double[] FUSION_VIEWPORT_P = {0.0600, 0.0670, 0.9400, 0.3334};
    private static final double[] FUSION_VIEWPORT_L = {0.2437, 0.0600, 0.7563, 0.8127};
    private static final String[] ALL_TYPES = {
            "A", "A_TURBO", "AB_HORIZONTALLY", "AB_OBLIQUE", "AB_ROTUND", "ABLR",
            "B", "B_TURBO", "BA_HORIZONTALLY", "BA_OBLIQUE", "BALR", "DIRECTION",
            "L", "LA_ROTUND", "LB_ROTUND", "LOAD", "LR_ROTUND", "MENU", "R",
            "RA_ROTUND", "RB_ROTUND", "REWIND", "SAVE", "SCREENSHOT", "SELECT",
            "SELECT_START", "SPEED", "SPEEDS", "START"};

    private PadBuiltin() {}

    /** 游戏内「星夜功能」：只收游戏内新功能，视图/排序留在游戏库界面不重复。 */
    public static void showFeatures(final Activity activity) {
        if (!alive(activity)) return;
        new AlertDialog.Builder(activity)
                .setTitle("星夜功能")
                .setItems(new String[]{"主题", "画面档（落槽/放大/全屏）", "按键2.5D仿真开关", "按键倾斜动态开关", "几何调试小字开关", "重新校准屏幕"},
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                dialog.dismiss();
                                if (which == 0) {
                                    ThemePanel.show(activity);
                                } else if (which == 1) {
                                    ChinBar.cycleScreen(activity);
                                } else if (which == 2) {
                                    StarlightSettings.onMiscClick(activity,
                                            StarlightSettings.ITEM_PAD25D);
                                } else if (which == 4) {
                                    ChinBar.toggleDebug(activity);
                                } else if (which == 5) {
                                    ChinBar.recalibrate(activity);
                                } else {
                                    boolean on = !PadTilt.isOn(activity);
                                    PadTilt.setOn(activity, on);
                                    toast(activity, "按键倾斜动态已" + (on ? "开启" : "关闭"));
                                }
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 按键编辑菜单入口：应用成功后 finish 编辑页，防编辑器保存覆盖新布局。 */
    public static void showFusion(Activity activity) {
        showFusion(activity, true);
    }

    private static void showFusion(final Activity activity, final boolean finishAfter) {
        if (!alive(activity)) return;
        int checked = prefs(activity).getInt("pad_fusion_choice", -1);
        new AlertDialog.Builder(activity)
                .setTitle("内置融合套装（机身+按键成套）")
                .setSingleChoiceItems(FUSION_LABELS, checked,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                dialog.dismiss();
                                try {
                                    applyFusion(activity, which);
                                    String msg = "已应用「" + FUSION_LABELS[which]
                                            + "」（重进游戏生效，画面已缩进机身槽，可在布局编辑里调大）";
                                    try {
                                        if (AppSettings.INSTANCE.isStretchToFit()) {
                                            msg += "；注意：设置里「拉伸以适合屏幕」开着，横屏画面会盖过机身槽，关掉它才生效";
                                        }
                                    } catch (Throwable ignored) {}
                                    toast(activity, msg);
                                    if (finishAfter) activity.finish();
                                } catch (Throwable t) {
                                    toast(activity, "应用失败：" + reason(t));
                                }
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 引导页点选入口：idx 0灰紫/1星夜黑/2斜排圆盘灰紫/3斜排圆盘黑。 */
    public static boolean applyFusionChoice(Activity activity, int idx) {
        try {
            applyFusion(activity, idx);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 一键成套：融合背景（竖+横）+ 同材质按键 + 对位布局几何。 */
    private static void applyFusion(Context c, int which) throws Exception {
        String id = FUSION_IDS[which];
        boolean oblique = which >= 2;
        JSONObject json = PadLayoutKit.currentOrDefault();
        File cur = PadLayoutKit.currentDir();
        File dst = PadLayoutKit.uniqueDir("pad_fusion_" + id);
        if (!dst.mkdirs()) throw new Exception("无法创建布局目录");
        PadLayoutKit.copyDir(cur, dst);
        // 按键图（全 29 键，后续添加按键也同材质）
        Map<String, String> icons = PadLayoutKit.iconMap(json);
        for (String type : ALL_TYPES) {
            String file = "pad_" + type.toLowerCase(Locale.US) + ".png";
            try {
                String asset = (oblique && "DIRECTION".equals(type))
                        ? "pads_fusion_" + id + "/direction_disc.png"
                        : "pads_fusion_" + id + "/" + type.toLowerCase(Locale.US) + ".png";
                copyAsset(c, asset, new File(dst, file));
                icons.put(type, file);
            } catch (Throwable ignored) {}
        }
        PadLayoutKit.writeIcons(json, icons);
        // 背景竖+横
        File bgP = new File(dst, "bg_fusion_" + id + ".png");
        copyAsset(c, "bgs/bg_fusion_" + id + ".png", bgP);
        json.put("portraitBackground", bgP.getAbsolutePath());
        File bgL = new File(dst, "bg_fusion_" + id + "_land.png");
        copyAsset(c, "bgs/bg_fusion_" + id + "_land.png", bgL);
        json.put("landscapeBackground", bgL.getAbsolutePath());
        // 对位几何：分数 * 窗口px / S = 设计dp（S含360适配因子，勿用realMetrics）
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float density = dm.density > 0 ? dm.density : 1f;
        int sw = c.getResources().getConfiguration().smallestScreenWidthDp;
        if (sw <= 0) sw = 360;
        double scale = density * sw / 360.0;
        int pw = Math.min(dm.widthPixels, dm.heightPixels);
        int ph = Math.max(dm.widthPixels, dm.heightPixels);
        json.put("portraitConfigs", fusionConfigs(
                oblique ? FUSION_GEO_P_OBLIQUE : FUSION_GEO_P, pw, ph, scale));
        json.put("landscapeConfigs", fusionConfigs(
                oblique ? FUSION_GEO_L_OBLIQUE : FUSION_GEO_L, ph, pw, scale));
        // 画面默认缩进机身屏幕槽（只写默认值，用户可自行调大）
        json.put("portraitViewport", viewportJson(FUSION_VIEWPORT_P));
        json.put("landscapeViewport", viewportJson(FUSION_VIEWPORT_L));
        json.put("name", FUSION_LABELS[which]);
        PadLayoutKit.writeJson(dst, json);
        AppSettings.INSTANCE.setLayoutConfigName(dst.getName());
        PadStyle.noteLayoutChanged(c, dst.getName());
        disableStretch();
        prefs(c).edit()
                .putInt("pad_fusion_choice", which)
                .putString("pad_fusion", id)
                .putString(KEY_STYLE, "pads_fusion_" + id)
                .putString(KEY_BG, "bg_fusion_" + id)
                .putBoolean(KEY_25D_ON, true)
                .apply();
    }

    private static JSONArray viewportJson(double[] v) throws Exception {
        JSONArray a = new JSONArray();
        for (double d : v) a.put(d);
        return a;
    }

    private static JSONArray fusionConfigs(String[][] geo,int wPx,int hPx,double scale) throws Exception {
        // 固定设计画布单系数：竖 720x1584，横 1584x720。
        // wPx/hPx 为调用时实测窗口像素（小窗/分屏同样适用），每次现算，不缓存。
        boolean portrait = wPx < hPx;
        double dw = portrait ? 720 : 1584;
        double dh = portrait ? 1584 : 720;
        double s = Math.min(wPx / dw, hPx / dh);
        double ox = (wPx - dw * s) / 2;
        double oy = (hPx - dh * s) / 2;
        JSONArray arr = new JSONArray();
        for (String[] g : geo) {
            double fx = Double.parseDouble(g[2]), fy = Double.parseDouble(g[3]);
            double fw = Double.parseDouble(g[4]), fh = Double.parseDouble(g[5]);
            String anchor = g[1];
            // 设计画布分数 -> 窗口像素矩形（等比 letterbox 居中）
            double X = ox + fx * dw * s;
            double Y = oy + fy * dh * s;
            double Wid = fw * dw * s;
            double Hei = fh * dh * s;
            // 锚点换算（单位 px/scale），判断方式与原实现一致
            double x, y;
            if (anchor.startsWith("RIGHT")) x = (wPx - X - Wid) / scale;
            else if (anchor.startsWith("CENTER")) x = (X + Wid / 2 - wPx / 2.0) / scale;
            else x = X / scale;
            if (anchor.endsWith("BOTTOM")) y = (hPx - Y - Hei) / scale;
            else if (anchor.endsWith("CENTER")) y = (Y + Hei / 2 - hPx / 2.0) / scale;
            else y = Y / scale;
            JSONObject o = new JSONObject();
            o.put("type", g[0]);
            o.put("baseLine", anchor);
            o.put("x", x);
            o.put("y", y);
            o.put("width", Wid / scale);
            o.put("height", Hei / scale);
            arr.put(o);
        }
        return arr;
    }

    /** 按键编辑菜单入口：应用成功后 finish 编辑页，防编辑器保存覆盖新布局。 */
    public static void showStyle(Activity activity) {
        showStyle(activity, true);
    }

    /** 按键编辑菜单入口：应用成功后 finish 编辑页，防编辑器保存覆盖新布局。 */
    public static void showBackground(Activity activity) {
        showBackground(activity, true);
    }

    private static void showStyle(final Activity activity, final boolean finishAfter) {
        if (!alive(activity)) return;
        int checked = indexOf(STYLE_IDS, prefs(activity).getString(KEY_STYLE, ""));
        new AlertDialog.Builder(activity)
                .setTitle("内置按键样式")
                .setSingleChoiceItems(STYLE_LABELS, checked,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                dialog.dismiss();
                                try {
                                    int n = applyStyle(activity, which);
                                    toast(activity, "已应用「" + STYLE_LABELS[which]
                                            + "」按键（" + n + "键，重进游戏生效）");
                                    if (finishAfter) activity.finish();
                                } catch (Throwable t) {
                                    toast(activity, "应用失败：" + reason(t));
                                }
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void showBackground(final Activity activity, final boolean finishAfter) {
        if (!alive(activity)) return;
        int checked = indexOf(BG_IDS, prefs(activity).getString(KEY_BG, ""));
        new AlertDialog.Builder(activity)
                .setTitle("内置背景")
                .setSingleChoiceItems(BG_LABELS, checked,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                dialog.dismiss();
                                try {
                                    applyBackground(activity, which);
                                    toast(activity, "已应用「" + BG_LABELS[which]
                                            + "」背景（重进游戏生效）");
                                    if (finishAfter) activity.finish();
                                } catch (Throwable t) {
                                    toast(activity, "应用失败：" + reason(t));
                                }
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 仿 Pad25d.apply：复制当前布局、逐键写入新样式图、写 icons、切换布局。 */
    private static int applyStyle(Context c, int which) throws Exception {
        String assetDir = STYLE_IDS[which];
        JSONObject json = PadLayoutKit.currentOrDefault();
        File cur = PadLayoutKit.currentDir();
        File dst = PadLayoutKit.uniqueDir(STYLE_DIRS[which]);
        if (!dst.mkdirs()) throw new Exception("无法创建布局目录");
        PadLayoutKit.copyDir(cur, dst);
        Map<String, String> icons = PadLayoutKit.iconMap(json);
        List<String> used = PadLayoutKit.usedTypes(json);
        int applied = 0;
        for (String type : used) {
            PadKeyType kt;
            try { kt = PadKeyType.valueOf(type); } catch (Throwable t) { continue; }
            String asset = assetDir + "/" + type.toLowerCase(Locale.US) + ".png";
            String file = "pad_" + type.toLowerCase(Locale.US) + ".png";
            try {
                copyAsset(c, asset, new File(dst, file));
            } catch (Throwable t) { continue; }
            PadLayoutKit.setIcon(icons, kt, file);
            applied++;
        }
        if (applied == 0) throw new Exception("当前布局没有可替换按键");
        json.put("name", STYLE_LABELS[which] + "按键");
        PadLayoutKit.writeIcons(json, icons);
        PadLayoutKit.writeJson(dst, json);
        AppSettings.INSTANCE.setLayoutConfigName(dst.getName());
        PadStyle.noteLayoutChanged(c, dst.getName());
        // 偏好同步：pad_style 记当前样式；pad_25d_on 与设置里的2.5D开关对齐
        // （只有实体2.5D加强算开启，披萨风/极简描边算关闭）
        prefs(c).edit()
                .putString(KEY_STYLE, assetDir)
                .putBoolean(KEY_25D_ON, which == 0)
                .apply();
        return applied;
    }

    /** 复制当前布局，背景图拷入新目录，portraitBackground 设绝对路径（无背景设 null）。 */
    private static void applyBackground(Context c, int which) throws Exception {
        JSONObject json = PadLayoutKit.currentOrDefault();
        File cur = PadLayoutKit.currentDir();
        File dst = PadLayoutKit.uniqueDir("pad_" + BG_IDS[which]);
        if (!dst.mkdirs()) throw new Exception("无法创建布局目录");
        PadLayoutKit.copyDir(cur, dst);
        if (which == BG_IDS.length - 1) {
            json.put("portraitBackground", JSONObject.NULL);
            json.put("landscapeBackground", JSONObject.NULL);
        } else {
            String file = BG_IDS[which] + ".png";
            File bg = new File(dst, file);
            copyAsset(c, "bgs/" + file, bg);
            json.put("portraitBackground", bg.getAbsolutePath());
            // v20 仿真套装同时写横屏；旧纯色无横图，显式 null 防残留旧横屏图
            if (BG_LAND[which] != null) {
                String landFile = BG_LAND[which] + ".png";
                File land = new File(dst, landFile);
                copyAsset(c, "bgs/" + landFile, land);
                json.put("landscapeBackground", land.getAbsolutePath());
            } else {
                json.put("landscapeBackground", JSONObject.NULL);
            }
        }
        String old = json.optString("name", "");
        String label = BG_LABELS[which] + "背景";
        json.put("name", old.isEmpty() || old.endsWith(label) ? label : old + "·" + label);
        PadLayoutKit.writeJson(dst, json);
        AppSettings.INSTANCE.setLayoutConfigName(dst.getName());
        PadStyle.noteLayoutChanged(c, dst.getName());
        prefs(c).edit().putString(KEY_BG, BG_IDS[which]).apply();
    }


    // ---------- v27 即时生效 ----------
    /** 基座现成热重载：applySettings("layoutConfigs","viewport") 重新读当前
     *  布局 -> setIconConfigs 换按键/背景 -> 更新画面矩形，不退游戏不丢进度。
     *  背景图按路径+修改时间查缓存，路径变即重绘。 */
    public static boolean hotReload(Activity activity) {
        try {
            if (!(activity instanceof EmulatorActivity)) return false;
            android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
            ((EmulatorActivity) activity).applySettings(
                    new String[]{"layoutConfigs", "viewport"},
                    dm.widthPixels > dm.heightPixels);
            ChinBar.onLayoutHotReloaded(activity);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 机身壳皮肤是否在用（融合套装或主题背景色）。 */
    static boolean shellActive(Context c) {
        SharedPreferences p = prefs(c);
        return !p.getString("pad_fusion", "").isEmpty()
                || !p.getString("theme_bg", "").isEmpty();
    }

    /** 画面矩形写回屏幕槽分数，与背景槽严格对齐。 */
    private static void writeSlotViewports(JSONObject json) throws Exception {
        json.put("portraitViewport", viewportJson(FUSION_VIEWPORT_P));
        json.put("landscapeViewport", viewportJson(FUSION_VIEWPORT_L));
    }

    /** 拉伸以适合屏幕会盖掉布局 viewport（基座全屏矩形），落槽前提是关掉它。 */
    private static void disableStretch() {
        try {
            if (AppSettings.INSTANCE.isStretchToFit()) {
                AppSettings.INSTANCE.setStretchToFit(false);
            }
        } catch (Throwable ignored) {}
    }

    // ---------- v26 主题面板应用接口（背景色/按键样式/无皮肤） ----------
    private static int lastFusionBgW = -1;
    private static int lastFusionBgH = -1;
    private static boolean sRefreshRetried = false;

    /** 已应用融合布局的背景文件随包更新：覆盖新版无字下巴背景，每进程一次。 */
    /** 返回 true 表示背景已按新容器尺寸重合成，调用方需热重载换图。 */
    public static boolean refreshFusionBackgrounds(Activity activity) {
        if (activity == null) return false;
        try {
            // v31：背景合成尺寸 = padContainer 内容尺寸，不再用 DisplayMetrics 全尺寸
            Rect cr = ChinBar.containerRect(activity);
            int w = cr.width();
            int h = cr.height();
            if (w <= 0 || h <= 0) {
                if (!sRefreshRetried) {
                    sRefreshRetried = true;
                    final Activity a = activity;
                    activity.getWindow().getDecorView().postDelayed(new Runnable() {
                        @Override public void run() {
                            sRefreshRetried = false;
                            refreshFusionBackgrounds(a);
                        }
                    }, 200);
                }
                return false;
            }
            if (w == lastFusionBgW && h == lastFusionBgH) return false;
            String id = prefs(activity).getString("pad_fusion", "");
            if (id.isEmpty()) return false;
            if (!prefs(activity).getString("theme_bg", "").isEmpty()) return false;
            JSONObject json = PadLayoutKit.readJson(PadLayoutKit.currentDir());
            if (json == null) return false;
            lastFusionBgW = w;
            lastFusionBgH = h;
            String[][] pairs = {
                    {"portraitBackground", "bgs/bg_fusion_" + id + ".png"},
                    {"landscapeBackground", "bgs/bg_fusion_" + id + "_land.png"}};
            for (String[] pair : pairs) {
                String path = json.optString(pair[0], "");
                if (path.contains("bg_fusion_")) {
                    File dst = new File(path);
                    boolean landscape = pair[1].endsWith("_land.png");
                    // v30：不再 copyAsset 直拷（基座两轴拉伸会放大比例失配，
                    // 壳黑边与下巴条错位）。按实际显示尺寸合成 letterbox
                    // 位图，位图尺寸 == 窗口尺寸，基座拉伸 = 恒等。
                    if (!bgLetterboxCompose(activity, pair[1], dst, landscape, w, h)) {
                        // 资产解码失败：回退旧直拷路径，保证有背景可用
                        copyAsset(activity, pair[1], dst);
                    }
                }
            }
            // v32：背景重合成路径不写回layout.json，避免覆盖ChinBar反解vp。
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 主题背景色：运行时生成机身渐变背景（竖+横），几何/映射/画面矩形不动。 */
    public static boolean applyThemeBackground(Activity activity, String colorId,
                                               int topColor, int botColor) {
        try {
            // v30：writeShellBg 改传实际显示尺寸（竖 min x max、横 max x min，
            // DisplayMetrics 现测）。位图与窗口同尺寸 -> 基座拉伸 = 恒等，
            // 壳黑边与 ChinBar 的下巴条像素级同框；writeShellBg 不改。
            Rect cr = ChinBar.containerRect(activity);
            int sw, sh;
            if (cr.width() > 0 && cr.height() > 0) {
                sw = Math.min(cr.width(), cr.height());
                sh = Math.max(cr.width(), cr.height());
            } else {
                DisplayMetrics dm = new DisplayMetrics();
                activity.getWindowManager().getDefaultDisplay().getMetrics(dm);
                sw = Math.min(dm.widthPixels, dm.heightPixels);
                sh = Math.max(dm.widthPixels, dm.heightPixels);
            }
            JSONObject json = PadLayoutKit.currentOrDefault();
            File dst = PadLayoutKit.uniqueDir("pad_theme_" + colorId);
            if (!dst.mkdirs()) return false;
            PadLayoutKit.copyDir(PadLayoutKit.currentDir(), dst);
            File bgP = new File(dst, "bg_theme_" + colorId + ".png");
            File bgL = new File(dst, "bg_theme_" + colorId + "_land.png");
            writeShellBg(bgP, sw, sh, topColor, botColor, false);
            writeShellBg(bgL, sh, sw, topColor, botColor, true);
            json.put("portraitBackground", bgP.getAbsolutePath());
            json.put("landscapeBackground", bgL.getAbsolutePath());
            // v32：保留json已有viewport反解值，不冲写设计分数。
            PadLayoutKit.writeJson(dst, json);
            AppSettings.INSTANCE.setLayoutConfigName(dst.getName());
            PadStyle.noteLayoutChanged(activity, dst.getName());
            disableStretch();
            prefs(activity).edit().putString("theme_bg", colorId)
                    .putString("theme_skin", "none").apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 把 assets 资产解码后按实际显示尺寸合成背景位图并写 PNG。
     * 竖图位图 = min(w,h) x max(w,h)，横图 = max(w,h) x min(w,h)；
     * 底色取资产左上角像素填充整图（壳外黑边带与资产边缘同色，过渡自然）；
     * 资产再等比画入该方向设计画布的 letterbox 矩形 (ox, oy, DW*s, DH*s)，
     * 与 writeShellBg / ChinBar.canvasFrame 完全同一组 s/ox/oy 公式。
     * 成功返回 true；资产解码/创建失败返回 false（调用方回退 copyAsset）。
     */
    private static boolean bgLetterboxCompose(Activity activity, String assetPath,
                                              File out, boolean landscape,
                                              int w, int h) {
        try {
            Bitmap src = bgAssetDecode(activity, assetPath);
            if (src == null) return false;
            int bw = landscape ? Math.max(w, h) : Math.min(w, h);
            int bh = landscape ? Math.min(w, h) : Math.max(w, h);
            if (bw <= 0 || bh <= 0) {
                src.recycle();
                return false;
            }
            Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            // 底色：资产左上角像素（取不到时兜底壳黑同色）
            int base = 0xFF12111A;
            try {
                base = src.getPixel(0, 0);
            } catch (Throwable ignored) {
            }
            c.drawColor(base);
            // 设计画布 -> 位图：单系数 s + 居中 offset（与 writeShellBg 同式）
            float dw = landscape ? 1584f : 720f;
            float dh = landscape ? 720f : 1584f;
            float s = Math.min(bw / dw, bh / dh);
            float ox = (bw - dw * s) / 2f;
            float oy = (bh - dh * s) / 2f;
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            c.drawBitmap(src, null,
                    new RectF(ox, oy, ox + dw * s, oy + dh * s), p);
            // v30 黑边带加高：补画与 bezel 同色带，容四颗独立药丸
            Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
            band.setColor(0xFF12121A);
            float[] bandRect = landscape
                    ? new float[]{356.4f, 585.1f, 1227.6f, 700f}
                    : new float[]{25.2f, 528.1f, 694.8f, 660f};
            c.drawRect(new RectF(ox + bandRect[0] * s, oy + bandRect[1] * s,
                    ox + bandRect[2] * s, oy + bandRect[3] * s), band);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            bmp.recycle();
            src.recycle();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 解码 assets 位图（ARGB_8888，保证可 getPixel）；失败返回 null。
     */
    private static Bitmap bgAssetDecode(Activity activity, String assetPath) {
        InputStream is = null;
        try {
            is = activity.getAssets().open(assetPath);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(is, null, o);
        } catch (Throwable t) {
            return null;
        } finally {
            if (is != null) {
                try {
                    is.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 自绘机身背景：渐变机身 + 黑框槽 + 纯色下巴（无文字）+ 喇叭孔。 */
    private static void writeShellBg(File out, int w, int h, int top, int bot,
                                     boolean landscape) throws Exception {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, top, bot, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        // 单一设计画布 -> 位图的等比映射（单系数 s + 居中 offset）
        float dw = landscape ? 1584f : 720f;
        float dh = landscape ? 720f : 1584f;
        float s = Math.min(w / dw, h / dh);
        float ox = (w - dw * s) / 2f;
        float oy = (h - dh * s) / 2f;
        // 设计坐标 (x, y, r, b)
        float[] bezel = landscape
                ? new float[]{356.4f, 25.2f, 1227.6f, 700f}
                : new float[]{25.2f, 63.4f, 694.8f, 660f};
        float[] slot = landscape
                ? new float[]{386.0f, 43.2f, 1198.0f, 585.1f}
                : new float[]{43.2f, 106.1f, 676.8f, 528.1f};
        float[] chin = landscape
                ? new float[]{396f, 592f, 1188f, 646f}
                : new float[]{72f, 542f, 648f, 596f};
        // 机身 bezel
        p.setColor(0xFF2A2738);
        c.drawRoundRect(new RectF(ox + bezel[0] * s, oy + bezel[1] * s,
                ox + bezel[2] * s, oy + bezel[3] * s), 28f * s, 28f * s, p);
        // 下巴：与 bezel 同色融合，画成 bezel 底色一部分，不画独立浮块描边
        c.drawRect(new RectF(ox + chin[0] * s, oy + chin[1] * s,
                ox + chin[2] * s, oy + chin[3] * s), p);
        // 黑框槽（slot 外扩 8 设计像素）
        p.setColor(0xFF12111A);
        c.drawRoundRect(new RectF(ox + slot[0] * s - 8f * s, oy + slot[1] * s - 8f * s,
                ox + slot[2] * s + 8f * s, oy + slot[3] * s + 8f * s),
                14f * s, 14f * s, p);
        // 喇叭孔（设计坐标：竖 sx=619.2 sy=1378.08 宽50.4 间距19.008；
        //           横 sx=1457.28 sy=604.8 宽110.88 间距8.64；孔高 5 设计像素）
        p.setColor(0x55000000);
        float sx = ox + (landscape ? 1457.28f : 619.2f) * s;
        float sy = oy + (landscape ? 604.8f : 1378.08f) * s;
        float sw = (landscape ? 110.88f : 50.4f) * s;
        float gap = (landscape ? 8.64f : 19.008f) * s;
        for (int i = 0; i < 5; i++) {
            c.drawRoundRect(new RectF(sx, sy + i * gap,
                    sx + sw, sy + i * gap + 5f * s), 3f * s, 3f * s, p);
        }
        try (FileOutputStream fos = new FileOutputStream(out)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        }
        bmp.recycle();
    }

    /** 主题按键样式：standard/colored/minimal/blank，几何与映射不动。 */
    public static boolean applyThemeKeys(Activity activity, String styleId) {
        try {
            String assetDir;
            if ("colored".equals(styleId)) assetDir = "pads_pizza";
            else if ("minimal".equals(styleId)) assetDir = "pads_orig";
            else assetDir = "pads_fusion_"
                    + ("black".equals(prefs(activity).getString("pad_fusion", ""))
                    ? "black" : "gray");
            JSONObject json = PadLayoutKit.currentOrDefault();
            File dst = PadLayoutKit.uniqueDir("pad_keys_" + styleId);
            if (!dst.mkdirs()) return false;
            PadLayoutKit.copyDir(PadLayoutKit.currentDir(), dst);
            Map<String, String> icons = PadLayoutKit.iconMap(json);
            int applied = 0;
            for (String type : ALL_TYPES) {
                String file = "pad_" + type.toLowerCase(Locale.US) + ".png";
                try {
                    if ("blank".equals(styleId)) {
                        writeBlankIcon(activity, assetDir + "/"
                                + type.toLowerCase(Locale.US) + ".png",
                                new File(dst, file));
                    } else {
                        copyAsset(activity, assetDir + "/"
                                + type.toLowerCase(Locale.US) + ".png",
                                new File(dst, file));
                    }
                    icons.put(type, file);
                    applied++;
                } catch (Throwable ignored) {}
            }
            if (applied == 0) return false;
            PadLayoutKit.writeIcons(json, icons);
            // v32：applyThemeKeys不写viewport，保留json反解vp。
            PadLayoutKit.writeJson(dst, json);
            AppSettings.INSTANCE.setLayoutConfigName(dst.getName());
            PadStyle.noteLayoutChanged(activity, dst.getName());
            if (shellActive(activity)) disableStretch();
            prefs(activity).edit().putString("theme_keys", styleId)
                    .putString("theme_skin", "none").apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 空白样式：标准键图降到极淡 alpha，只留轮廓感。 */
    private static void writeBlankIcon(Context c, String asset, File out) throws Exception {
        Bitmap src;
        try (InputStream in = c.getAssets().open(asset)) {
            src = BitmapFactory.decodeStream(in);
        }
        if (src == null) throw new Exception("no icon " + asset);
        Bitmap bmp = Bitmap.createBitmap(src.getWidth(), src.getHeight(),
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setAlpha(46);
        canvas.drawBitmap(src, 0, 0, p);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        }
        src.recycle();
        bmp.recycle();
    }

    /** 完整皮肤「无」：清背景图，保留按键与几何。 */
    public static boolean applyThemeNone(Activity activity) {
        try {
            JSONObject json = PadLayoutKit.currentOrDefault();
            File dst = PadLayoutKit.uniqueDir("pad_theme_none");
            if (!dst.mkdirs()) return false;
            PadLayoutKit.copyDir(PadLayoutKit.currentDir(), dst);
            json.put("portraitBackground", JSONObject.NULL);
            json.put("landscapeBackground", JSONObject.NULL);
            // v32：applyThemeNone保留json已有viewport反解值原样。
            PadLayoutKit.writeJson(dst, json);
            AppSettings.INSTANCE.setLayoutConfigName(dst.getName());
            PadStyle.noteLayoutChanged(activity, dst.getName());
            prefs(activity).edit().putString("theme_bg", "")
                    .putString("theme_skin", "none").apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void copyAsset(Context c, String asset, File dst) throws Exception {
        try (InputStream in = c.getAssets().open(asset);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static boolean alive(Activity a) {
        return a != null && !a.isFinishing() && !a.isDestroyed();
    }

    private static int indexOf(String[] arr, String v) {
        if (v != null) {
            for (int i = 0; i < arr.length; i++) if (arr[i].equals(v)) return i;
        }
        return -1;
    }

    private static String reason(Throwable t) {
        String m = t.getMessage();
        return (m == null || m.isEmpty()) ? t.getClass().getSimpleName() : m;
    }

    private static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_LONG).show();
    }
}
