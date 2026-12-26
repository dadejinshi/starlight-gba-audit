package com.poketools.gba.emulator.gamelib;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;


public final class ThemePanel {
    private static Dialog currentDialog;
    // v27：点选原地更新选中态+预览，对话框不销毁重建（旧版 dismiss+show 是闪屏根因）
    private static PreviewView currentPreview;
    private static final List<Object[]> registry = new ArrayList<>(); // {kind,id,itemView}
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final AtomicInteger generation = new AtomicInteger();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final String PREF_NAME = "gamelib_pref";
    private static final String KEY_THEME_BG = "theme_bg";
    private static final String KEY_THEME_KEYS = "theme_keys";
    private static final String KEY_THEME_SKIN = "theme_skin";
    private static final String KEY_PAD_FUSION = "pad_fusion";

    private static final int DP_48 = 48;
    private static final int DP_13 = 13;
    private static final int DP_2_5 = 3; // approx for stroke
    private static final int SP_10 = 10;
    private static final int MAX_LABEL_WIDTH_DP = 64;

    public static void show(Activity activity) {
        if (currentDialog != null && currentDialog.isShowing()) return;
        registry.clear();
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        // 不透明深色窗口背景 + 不压暗游戏层，杜绝透明窗口闪白/闪游戏画面
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0xFF0A0A14));
        dialog.getWindow().setDimAmount(0f);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xF20A0A14);
        root.setPadding(20, 20, 20, 20);

        // Header
        TextView title = new TextView(activity);
        title.setText("主题");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setGravity(Gravity.CENTER_VERTICAL);
        
        TextView closeBtn = new TextView(activity);
        closeBtn.setText("关闭");
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setTextSize(18);
        closeBtn.setPadding(20, 0, 0, 0);
        closeBtn.setOnClickListener(v -> closeWithFade(dialog, root));

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(closeBtn);
        root.addView(header);

        // Content Container (Horizontal in Land, Vertical in Port)
        android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        boolean isLand = dm.widthPixels > dm.heightPixels; // actual window size; Configuration can lag after direction switch
        LinearLayout contentContainer = new LinearLayout(activity);
        contentContainer.setOrientation(isLand ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        contentContainer.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        
        // Preview View
        PreviewView preview = new PreviewView(activity, isLand);
        int previewSize = isLand ? ViewGroup.LayoutParams.MATCH_PARENT : dpToPx(activity, 200);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(isLand ? 0 : ViewGroup.LayoutParams.MATCH_PARENT, isLand ? ViewGroup.LayoutParams.MATCH_PARENT : previewSize);
        if (isLand) previewParams.weight = 1;
        preview.setLayoutParams(previewParams);
        contentContainer.addView(preview);

        // Options Scroll
        ScrollView optionsScroll = new ScrollView(activity);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(isLand ? 0 : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if (isLand) scrollParams.weight = 1;
        optionsScroll.setLayoutParams(scrollParams);
        
        LinearLayout optionsLayout = new LinearLayout(activity);
        optionsLayout.setOrientation(LinearLayout.VERTICAL);
        optionsLayout.setPadding(0, isLand ? 4 : 20, 0, isLand ? 8 : 20);
        
        // Rows
        optionsLayout.addView(createRow(activity, "背景颜色", RowType.BACKGROUND, preview, isLand));
        optionsLayout.addView(createRow(activity, "按键样式", RowType.KEYS, preview, isLand));
        optionsLayout.addView(createRow(activity, "完整皮肤", RowType.SKIN, preview, isLand));

        optionsScroll.addView(optionsLayout);
        contentContainer.addView(optionsScroll);
        root.addView(contentContainer);

        // Footer
        TextView footer = new TextView(activity);
        footer.setText("点选即时生效");
        footer.setTextColor(Color.GRAY);
        footer.setTextSize(12);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, 10, 0, 0);
        root.addView(footer);

        dialog.setContentView(root);
        currentDialog = dialog;
        currentPreview = preview;
        dialog.setOnDismissListener(d -> {
            if (currentDialog == dialog) {
                currentDialog = null;
                currentPreview = null;
                registry.clear();
            }
        });
        root.setAlpha(0f);
        dialog.show();
        root.animate().alpha(1f).setDuration(180).start();
    }

    private static void closeWithFade(Dialog dialog, View root) {
        root.animate().alpha(0f).setDuration(140)
                .withEndAction(() -> {
                    try { dialog.dismiss(); } catch (Throwable ignored) {}
                }).start();
    }

    /** 原地刷新选中描边与预览，不销毁对话框。 */
    private static void refreshSelection(Activity activity) {
        SharedPreferences sp = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String bg = sp.getString(KEY_THEME_BG, "");
        String keys = sp.getString(KEY_THEME_KEYS, "standard");
        String skin = sp.getString(KEY_THEME_SKIN, "none");
        for (Object[] e : registry) {
            String kind = (String) e[0];
            String id = (String) e[1];
            View item = (View) e[2];
            boolean sel = ("bg".equals(kind) && id.equals(bg))
                    || ("keys".equals(kind) && id.equals(keys))
                    || ("skin".equals(kind) && id.equals(skin));
            item.setTag(sel);
            invalidateTree(item);
            if (item instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) item;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View child = g.getChildAt(i);
                    if (child instanceof TextView) child.setAlpha(sel ? 1.0f : 0.7f);
                }
            }
        }
        if (currentPreview != null) currentPreview.invalidate();
    }

    private static void invalidateTree(View v) {
        v.invalidate();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) invalidateTree(g.getChildAt(i));
        }
    }

    private static void register(String kind, String id, View item) {
        registry.add(new Object[]{kind, id, item});
    }

    /**
     * 点选应用：先乐观写 prefs 原地更新选中态/预览，文件 IO 放后台线程，
     * 成功回 UI 线程热重载即时生效；失败回滚 prefs 并恢复选中态。
     * 连续点选只让最后一次热重载（generation）。
     */
    private static void applyAsync(final Activity activity, final Runnable optimisticPrefs,
                                   final Callable<Boolean> work) {
        final SharedPreferences sp = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        final String snapBg = sp.getString(KEY_THEME_BG, "");
        final String snapKeys = sp.getString(KEY_THEME_KEYS, "standard");
        final String snapSkin = sp.getString(KEY_THEME_SKIN, "none");
        final String snapFusion = sp.getString(KEY_PAD_FUSION, "");
        final int gen = generation.incrementAndGet();
        optimisticPrefs.run();
        refreshSelection(activity);
        executor.execute(() -> {
            boolean ok = false;
            try { ok = Boolean.TRUE.equals(work.call()); } catch (Throwable ignored) {}
            final boolean success = ok;
            mainHandler.post(() -> {
                if (gen != generation.get()) return; // 已有更新的点选
                if (success) {
                    PadBuiltin.hotReload(activity);
                    refreshSelection(activity);
                } else {
                    sp.edit().putString(KEY_THEME_BG, snapBg)
                            .putString(KEY_THEME_KEYS, snapKeys)
                            .putString(KEY_THEME_SKIN, snapSkin)
                            .putString(KEY_PAD_FUSION, snapFusion).apply();
                    refreshSelection(activity);
                    Toast.makeText(activity, "应用失败", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private enum RowType { BACKGROUND, KEYS, SKIN }

    private static View createRow(Context ctx, String label, RowType type, final PreviewView preview, boolean isLand) {
        final int thumbDp = isLand ? 40 : DP_48;
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.VERTICAL);
        
        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(Color.WHITE);
        lbl.setTextSize(isLand ? 13 : 14);
        lbl.setPadding(0, isLand ? 6 : 0, 0, isLand ? 4 : 10);
        row.addView(lbl);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout items = new LinearLayout(ctx);
        items.setOrientation(LinearLayout.HORIZONTAL);
        items.setPadding(10, 0, 10, 0);
        
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        
        if (type == RowType.BACKGROUND) {
            String[][] colors = {
                {"arctic", "极地白", "#F2F2F0", "#D8D8D2"},
                {"banana", "香蕉黄", "#FFC93C", "#F39C12"},
                {"blueberry", "蓝莓蓝", "#2E7CF6", "#1B4FBC"},
                {"cherry", "樱桃红", "#E63946", "#B71C2E"},
                {"chocolate", "巧克力", "#7B4B2A", "#4E2C17"},
                {"dragonfruit", "火龙果", "#FF3E9A", "#C2187A"},
                {"grape", "葡萄紫", "#8E44AD", "#5E2B97"},
                {"lime", "青柠绿", "#A8D93A", "#6FA31C"}
            };
            String currentBg = sp.getString(KEY_THEME_BG, "");
            
            for (String[] c : colors) {
                boolean selected = c[0].equals(currentBg);
                View item = createColorItem(ctx, thumbDp, c[1], Color.parseColor(c[2]), Color.parseColor(c[3]), selected, v ->
                    applyAsync((Activity) ctx,
                        () -> sp.edit().putString(KEY_THEME_BG, c[0]).putString(KEY_THEME_SKIN, "none").apply(),
                        () -> PadBuiltin.applyThemeBackground((Activity) ctx, c[0], Color.parseColor(c[2]), Color.parseColor(c[3]))));
                register("bg", c[0], item);
                items.addView(item);
            }
        } else if (type == RowType.KEYS) {
            String[] styles = {"standard", "colored", "minimal", "blank"};
            String[] labels = {"标准", "彩色", "极简", "空白"};
            String currentKeys = sp.getString(KEY_THEME_KEYS, "standard");
            
            for (int i = 0; i < styles.length; i++) {
                final int idx = i;
                boolean selected = styles[idx].equals(currentKeys);
                View item = createKeyItem(ctx, thumbDp, labels[idx], styles[idx], selected, v ->
                    applyAsync((Activity) ctx,
                        () -> sp.edit().putString(KEY_THEME_KEYS, styles[idx]).putString(KEY_THEME_SKIN, "none").apply(),
                        () -> PadBuiltin.applyThemeKeys((Activity) ctx, styles[idx])));
                register("keys", styles[idx], item);
                items.addView(item);
            }
        } else if (type == RowType.SKIN) {
            String currentSkin = sp.getString(KEY_THEME_SKIN, "none");
            String currentFusion = sp.getString(KEY_PAD_FUSION, "");
            
            // None
            boolean selNone = "none".equals(currentSkin);
            View noneItem = createTextItem(ctx, thumbDp, "无", selNone, v ->
                applyAsync((Activity) ctx,
                    () -> sp.edit().putString(KEY_THEME_SKIN, "none").putString(KEY_THEME_BG, "").apply(),
                    () -> PadBuiltin.applyThemeNone((Activity) ctx)));
            register("skin", "none", noneItem);
            items.addView(noneItem);

            // Fusion Skins
            String[] fusions = {"fusion0", "fusion1", "fusion2", "fusion3"};
            String[] fLabels = {"融合灰紫", "星夜黑", "斜排圆盘", "斜排星夜黑"};
            int[] fIndices = {0, 1, 2, 3};
            
            for (int i = 0; i < fusions.length; i++) {
                final int idx = i;
                // Logic: if skin is this fusion, it's selected. 
                // Note: Pizza logic says full skin overrides bg/keys. 
                // Here we map fusion skins to "full skin" concept for simplicity as per prompt.
                boolean sel = currentSkin.equals(fusions[idx]);
                View fusionItem = createTextItem(ctx, thumbDp, fLabels[idx], sel, v ->
                    applyAsync((Activity) ctx,
                        () -> sp.edit().putString(KEY_THEME_SKIN, fusions[idx])
                                  .putString(KEY_THEME_BG, "")
                                  .putString(KEY_PAD_FUSION, fIndices[idx] % 2 == 0 ? "gray" : "black")
                                  .apply(),
                        () -> PadBuiltin.applyFusionChoice((Activity) ctx, fIndices[idx])));
                register("skin", fusions[idx], fusionItem);
                items.addView(fusionItem);
            }
            
            // Import Zip Placeholder
            items.addView(createTextItem(ctx, thumbDp, "导入ZIP", false, v -> {
                Toast.makeText(ctx, "导入 zip 在游戏库设置里", Toast.LENGTH_LONG).show();
            }));
        }
        
        hsv.addView(items);
        row.addView(hsv);
        return row;
    }

    private static View createColorItem(Context ctx, int thumbDp, String label, int colorTop, int colorBot, boolean selected, View.OnClickListener listener) {
        LinearLayout item = new LinearLayout(ctx);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(dpToPx(ctx, 4), dpToPx(ctx, 2), dpToPx(ctx, 4), dpToPx(ctx, 2));
        item.setOnClickListener(listener);
        item.setTag(selected);

        // Thumbnail
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{colorTop, colorBot});
        gd.setShape(GradientDrawable.OVAL);
        gd.setSize(dpToPx(ctx, thumbDp), dpToPx(ctx, thumbDp));
        
        View thumb = new View(ctx);
        thumb.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dpToPx(ctx, thumbDp), dpToPx(ctx, thumbDp));
        lp.setMargins(dpToPx(ctx, 3), dpToPx(ctx, 3), dpToPx(ctx, 3), dpToPx(ctx, 3)); // Padding simulation
        thumb.setLayoutParams(lp);
        
        // Selection Border handled in draw or simple background wrapper? 
        // Using a wrapper view for border is easier than custom draw for simple oval
        final FrameLayout borderWrapper = new FrameLayout(ctx) {
            @Override
            protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                if ((boolean)item.getTag()) {
                    Paint p = new Paint();
                    p.setColor(Color.WHITE);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dpToPx(ctx, 2.5f));
                    RectF r = new RectF(0, 0, getWidth(), getHeight());
                    canvas.drawRoundRect(r, dpToPx(ctx, 13), dpToPx(ctx, 13), p);
                }
            }
        };
        borderWrapper.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(ctx, thumbDp) + dpToPx(ctx, 6), dpToPx(ctx, thumbDp) + dpToPx(ctx, 6)));
        borderWrapper.addView(thumb);
        item.addView(borderWrapper);

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(SP_10);
        tv.setTextColor(Color.WHITE);
        tv.setMaxWidth(dpToPx(ctx, MAX_LABEL_WIDTH_DP));
        tv.setSingleLine(true);
        tv.setAlpha(selected ? 1.0f : 0.7f);
        item.addView(tv);

        return item;
    }

    private static View createKeyItem(Context ctx, int thumbDp, String label, String styleId, boolean selected, View.OnClickListener listener) {
        LinearLayout item = new LinearLayout(ctx);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(dpToPx(ctx, 4), dpToPx(ctx, 2), dpToPx(ctx, 4), dpToPx(ctx, 2));
        item.setOnClickListener(listener);
        item.setTag(selected);

        // Custom Draw Thumbnail for Keys
        View thumb = new View(ctx) {
            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                int w = getWidth();
                int h = getHeight();
                
                // Base shape
                p.setStyle(Paint.Style.FILL);
                if (styleId.equals("standard")) p.setColor(Color.GRAY);
                else if (styleId.equals("colored")) p.setColor(Color.RED); // Rep A button
                else if (styleId.equals("minimal")) p.setColor(0xFF23232F); // dark bg so white ring/glyph reads
                else p.setColor(Color.argb(100, 255, 255, 255)); // Blank

                float radius = w / 2f;
                
                canvas.drawCircle(w/2, h/2, radius - 5, p);
                if (styleId.equals("minimal")) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setColor(Color.WHITE);
                    p.setStrokeWidth(dpToPx(ctx, 2));
                    canvas.drawCircle(w/2, h/2, radius - 5, p);
                }

                // Glyph
                p.setStyle(Paint.Style.FILL);
                p.setColor(styleId.equals("standard") ? Color.BLACK : Color.WHITE);
                p.setTextSize(dpToPx(ctx, 16));
                p.setTextAlign(Paint.Align.CENTER);
                String glyph = styleId.equals("standard") || styleId.equals("colored") || styleId.equals("minimal") ? "A" : "";
                if (!glyph.isEmpty()) canvas.drawText(glyph, w/2, h/2 + dpToPx(ctx, 6), p);
            }
        };
        thumb.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(ctx, thumbDp), dpToPx(ctx, thumbDp)));
        
        final FrameLayout borderWrapper = new FrameLayout(ctx) {
            @Override
            protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                if ((boolean)item.getTag()) {
                    Paint p = new Paint();
                    p.setColor(Color.WHITE);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dpToPx(ctx, 2.5f));
                    RectF r = new RectF(0, 0, getWidth(), getHeight());
                    canvas.drawRoundRect(r, dpToPx(ctx, 13), dpToPx(ctx, 13), p);
                }
            }
        };
        borderWrapper.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(ctx, thumbDp) + dpToPx(ctx, 6), dpToPx(ctx, thumbDp) + dpToPx(ctx, 6)));
        borderWrapper.addView(thumb);
        item.addView(borderWrapper);

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(SP_10);
        tv.setTextColor(Color.WHITE);
        tv.setMaxWidth(dpToPx(ctx, MAX_LABEL_WIDTH_DP));
        tv.setSingleLine(true);
        tv.setAlpha(selected ? 1.0f : 0.7f);
        item.addView(tv);
        return item;
    }

    private static View createTextItem(Context ctx, int thumbDp, String label, boolean selected, View.OnClickListener listener) {
        LinearLayout item = new LinearLayout(ctx);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(dpToPx(ctx, 4), dpToPx(ctx, 2), dpToPx(ctx, 4), dpToPx(ctx, 2));
        item.setOnClickListener(listener);
        item.setTag(selected);

        View thumb = new View(ctx) {
             @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
                fp.setStyle(Paint.Style.FILL);
                fp.setColor(0xFF2C2C54);
                canvas.drawRoundRect(new RectF(3, 3, getWidth()-3, getHeight()-3), dpToPx(ctx, 13), dpToPx(ctx, 13), fp);
                fp.setColor(Color.WHITE);
                fp.setTextSize(dpToPx(ctx, 16));
                fp.setTextAlign(Paint.Align.CENTER);
                if (label.length() > 0) canvas.drawText(label.substring(0, 1), getWidth()/2f, getHeight()/2f + dpToPx(ctx, 6), fp);
                if ((boolean)item.getTag()) {
                    Paint p = new Paint();
                    p.setColor(Color.WHITE);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dpToPx(ctx, 2.5f));
                    RectF r = new RectF(0, 0, getWidth(), getHeight());
                    canvas.drawRoundRect(r, dpToPx(ctx, 13), dpToPx(ctx, 13), p);
                }
            }
        };
        thumb.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(ctx, thumbDp) + dpToPx(ctx, 6), dpToPx(ctx, thumbDp) + dpToPx(ctx, 6)));
        item.addView(thumb);

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(SP_10);
        tv.setTextColor(Color.WHITE);
        tv.setMaxWidth(dpToPx(ctx, MAX_LABEL_WIDTH_DP));
        tv.setSingleLine(true);
        tv.setAlpha(selected ? 1.0f : 0.7f);
        item.addView(tv);
        return item;
    }

    private static int dpToPx(Context ctx, float dp) {
        return (int) (dp * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    // Self-drawn Preview View
    static class PreviewView extends View {
        private final boolean landscape;
        public PreviewView(Context ctx, boolean landscape) {
            super(ctx);
            this.landscape = landscape;
            setBackgroundColor(Color.TRANSPARENT);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w == 0 || h == 0) return;

            SharedPreferences sp = getContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String bgId = sp.getString(KEY_THEME_BG, "");
            String keyStyle = sp.getString(KEY_THEME_KEYS, "standard");
            String skin = sp.getString(KEY_THEME_SKIN, "none");
            String fusion = sp.getString(KEY_PAD_FUSION, "");

            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            
            // 1. Body Background
            int bodyColorStart = Color.DKGRAY;
            int bodyColorEnd = Color.BLACK;
            
            if ("none".equals(skin)) {
                if ("arctic".equals(bgId)) { bodyColorStart = 0xFFF2F2F0; bodyColorEnd = 0xFFD8D8D2; }
                else if ("banana".equals(bgId)) { bodyColorStart = 0xFFFFC93C; bodyColorEnd = 0xFFF39C12; }
                else if ("blueberry".equals(bgId)) { bodyColorStart = 0xFF2E7CF6; bodyColorEnd = 0xFF1B4FBC; }
                else if ("cherry".equals(bgId)) { bodyColorStart = 0xFFE63946; bodyColorEnd = 0xFFB71C2E; }
                else if ("chocolate".equals(bgId)) { bodyColorStart = 0xFF7B4B2A; bodyColorEnd = 0xFF4E2C17; }
                else if ("dragonfruit".equals(bgId)) { bodyColorStart = 0xFFFF3E9A; bodyColorEnd = 0xFFC2187A; }
                else if ("grape".equals(bgId)) { bodyColorStart = 0xFF8E44AD; bodyColorEnd = 0xFF5E2B97; }
                else if ("lime".equals(bgId)) { bodyColorStart = 0xFFA8D93A; bodyColorEnd = 0xFF6FA31C; }
            } else {
                // Fusion Colors
                if ("fusion0".equals(skin) || "gray".equals(fusion)) { bodyColorStart = 0xFF808080; bodyColorEnd = 0xFF404040; }
                else { bodyColorStart = 0xFF202020; bodyColorEnd = 0xFF000000; } // Black/Dark
            }

            // Draw Body: fixed handheld aspect, centered (no stretch)
            boolean wide = landscape;
            float bodyW, bodyH;
            if (wide) { bodyH = h * 0.92f; bodyW = Math.min(w * 0.96f, bodyH * 2.05f); bodyH = bodyW / 2.05f; }
            else { bodyW = w * 0.92f; bodyH = Math.min(h * 0.96f, bodyW / 0.52f); bodyW = bodyH * 0.52f; }
            float bx = (w - bodyW) / 2f, by = (h - bodyH) / 2f;
            RectF bodyRect = new RectF(bx, by, bx + bodyW, by + bodyH);
            float margin = bodyW * 0.04f;
            GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{bodyColorStart, bodyColorEnd});
            gd.setBounds((int)bodyRect.left, (int)bodyRect.top, (int)bodyRect.right, (int)bodyRect.bottom);
            gd.setCornerRadius(bodyW * 0.045f);
            gd.draw(canvas);

            // Screen 3:2
            float screenW = wide ? bodyW * 0.46f : bodyW * 0.84f;
            float screenH = screenW * 2f / 3f;
            float screenX = bodyRect.centerX() - screenW / 2;
            float screenY = wide ? bodyRect.top + bodyH * 0.09f : bodyRect.top + bodyH * 0.07f;
            RectF bezel = new RectF(screenX - bodyW*0.025f, screenY - bodyW*0.025f,
                    screenX + screenW + bodyW*0.025f, screenY + screenH + bodyH*0.07f);
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF14141C);
            canvas.drawRoundRect(bezel, bodyW*0.03f, bodyW*0.03f, p);
            RectF contentRect = new RectF(screenX, screenY, screenX + screenW, screenY + screenH);
            p.setShader(new android.graphics.LinearGradient(contentRect.left, contentRect.top, contentRect.right, contentRect.bottom, 0xFF3A5A8C, 0xFF16263F, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(contentRect, p);
            p.setShader(null);

            // Chin pills inside bezel bottom (both orientations)
            float chinH = Math.max(6f, bodyH * 0.055f);
            float chinY = bezel.bottom - chinH - bodyH * 0.012f;
            String[] chinLabels = {"保存", "1\u00d7", "\u21c4", "读取"};
            float chinGap = screenW * 0.02f;
            float chinW = (screenW - chinGap * 3) / 4f;
            for (int i = 0; i < 4; i++) {
                float cx0 = screenX + i * (chinW + chinGap);
                p.setStyle(Paint.Style.FILL); p.setColor(0xFF3A3654);
                canvas.drawRoundRect(new RectF(cx0, chinY, cx0 + chinW, chinY + chinH), chinH / 2, chinH / 2, p);
                p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(chinH * 0.62f);
                canvas.drawText(chinLabels[i], cx0 + chinW / 2, chinY + chinH * 0.72f, p);
            }

            if (wide) {
                // Landscape body: dpad left of bezel, A/B right, never over screen/chin
                float sideW = bezel.left - bodyRect.left; // left wing width
                float dpadSize = Math.min(sideW * 0.78f, bodyH * 0.52f);
                float dpadX = bodyRect.left + (sideW - dpadSize) / 2f;
                float dpadY = bodyRect.centerY() - dpadSize / 2f + bodyH * 0.06f;
                drawDpad(canvas, p, dpadX, dpadY, dpadSize, keyStyle);
                float btnSize = Math.min(sideW * 0.40f, bodyH * 0.30f);
                float btnGap = btnSize * 0.22f;
                float abX = bezel.right + (sideW - (btnSize * 2 + btnGap)) / 2f;
                float abY = bodyRect.centerY() - (btnSize * 2 + btnGap) / 2f + bodyH * 0.06f;
                drawButton(canvas, p, abX, abY + btnSize + btnGap, btnSize, "B", keyStyle);
                drawButton(canvas, p, abX + btnSize + btnGap, abY, btnSize, "A", keyStyle);
                // L/R top corners
                float lrW = sideW * 0.62f, lrH = bodyH * 0.11f;
                drawPill(canvas, p, bodyRect.left + (sideW - lrW) / 2f, bodyRect.top + bodyH * 0.06f, lrW, lrH, "L");
                drawPill(canvas, p, bezel.right + (sideW - lrW) / 2f, bodyRect.top + bodyH * 0.06f, lrW, lrH, "R");
                // SEL/STA bottom center under bezel
                float pillW = bodyW * 0.075f, pillH = Math.max(6f, bodyH * 0.05f);
                float ssGap = pillW * 0.5f;
                float ssX = bodyRect.centerX() - (pillW * 2 + ssGap) / 2f;
                float ssY = bodyRect.bottom - bodyH * 0.045f - pillH;
                drawPill(canvas, p, ssX, ssY, pillW, pillH, "SEL");
                drawPill(canvas, p, ssX + pillW + ssGap, ssY, pillW, pillH, "STA");
            } else {
                float ctrlTop = bezel.bottom + bodyH * 0.04f;
                float ctrlH = Math.max(10f, bodyRect.bottom - ctrlTop - bodyH * 0.05f);
                float dpadSize = Math.min(ctrlH * 0.92f, bodyW * 0.24f);
                float dpadX = bodyRect.left + bodyW * 0.07f;
                float dpadY = ctrlTop + (ctrlH - dpadSize) / 2;
                drawDpad(canvas, p, dpadX, dpadY, dpadSize, keyStyle);
                float btnSize = dpadSize * 0.62f;
                float btnGap = btnSize * 0.25f;
                float abX = bodyRect.right - bodyW * 0.07f - btnSize * 2 - btnGap;
                float abY = ctrlTop + (ctrlH - (btnSize * 2 + btnGap)) / 2;
                drawButton(canvas, p, abX, abY + btnSize + btnGap, btnSize, "B", keyStyle);
                drawButton(canvas, p, abX + btnSize + btnGap, abY, btnSize, "A", keyStyle);
                float pillW = bodyW * 0.11f, pillH = Math.max(6f, bodyH * 0.035f);
                float ssY = bodyRect.bottom - bodyH * 0.055f - pillH;
                float ssGap = pillW * 0.6f;
                float ssX = bodyRect.centerX() - (pillW * 2 + ssGap) / 2;
                drawPill(canvas, p, ssX, ssY, pillW, pillH, "SEL");
                drawPill(canvas, p, ssX + pillW + ssGap, ssY, pillW, pillH, "STA");
            }
        }

        private void drawDpad(Canvas c, Paint p, float x, float y, float size, String style) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(getKeyColor(style, false));
            
            float arm = size / 3;
            float center = size / 2;
            
            // Cross shape
            // Vertical
            c.drawRect(x + center - arm/2, y, x + center + arm/2, y + size, p);
            // Horizontal
            c.drawRect(x, y + center - arm/2, x + size, y + center + arm/2, p);
            
            // Minimal style outline
            if ("minimal".equals(style)) {
                p.setColor(Color.WHITE);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2);
                c.drawRect(x + center - arm/2, y, x + center + arm/2, y + size, p);
                c.drawRect(x, y + center - arm/2, x + size, y + center + arm/2, p);
            }
        }

        private void drawButton(Canvas c, Paint p, float x, float y, float size, String label, String style) {
            p.setStyle(Paint.Style.FILL);
            int color = getKeyColor(style, false);
            if ("colored".equals(style) && "A".equals(label)) color = Color.RED; // Example variation
            if ("colored".equals(style) && "B".equals(label)) color = Color.YELLOW;
            
            p.setColor(color);
            c.drawCircle(x + size/2, y + size/2, size/2, p);
            
            if ("minimal".equals(style)) {
                p.setColor(Color.WHITE);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2);
                c.drawCircle(x + size/2, y + size/2, size/2, p);
            }
            
            if (!"blank".equals(style) && !"minimal".equals(style)) {
                 p.setStyle(Paint.Style.FILL);
                 p.setColor(Color.BLACK);
                 p.setTextSize(size * 0.5f);
                 p.setTextAlign(Paint.Align.CENTER);
                 c.drawText(label, x + size/2, y + size/2 + size*0.15f, p);
            }
        }

        private void drawPill(Canvas c, Paint p, float x, float y, float w, float h, String label) {
            p.setColor(Color.DKGRAY);
            p.setStyle(Paint.Style.FILL);
            c.drawRoundRect(new RectF(x, y, x+w, y+h), 5, 5, p);
        }

        private int getKeyColor(String style, boolean isShoulder) {
            if ("blank".equals(style)) return Color.argb(50, 255, 255, 255);
            if ("minimal".equals(style)) return Color.TRANSPARENT;
            if ("colored".equals(style)) return isShoulder ? Color.BLUE : Color.GRAY; // Simplified
            return Color.GRAY; // Standard
        }
    }
}