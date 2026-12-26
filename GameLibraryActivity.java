package com.poketools.gba.emulator.gamelib;

import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.peke.tools.top.component.bean.FileNameBean;
import com.peke.tools.top.component.sevenzip.IInArchive;
import com.peke.tools.top.component.sevenzip.IInStream;
import com.peke.tools.top.component.sevenzip.SevenZip;
import com.peke.tools.top.component.sevenzip.impl.RandomAccessFileInStream;
import com.peke.tools.top.component.sevenzip.simple.ISimpleInArchive;
import com.peke.tools.top.component.sevenzip.simple.ISimpleInArchiveItem;
import com.poketools.gba.emulator.activity.EmulatorActivity;
import com.poketools.gba.emulator.activity.FileScanActivity;
import com.poketools.gba.emulator.activity.MainActivity;
import com.poketools.gba.emulator.activity.SettingsActivity;
import com.poketools.gba.emulator.bean.RomFileResult;
import com.poketools.gba.emulator.bean.SaveSlot;
import com.poketools.gba.emulator.bean.XFile;
import com.poketools.gba.emulator.settings.FilePathConfigs;
import com.poketools.gba.emulator.utils.RomUtils;
import com.poketools.gba.emulator.utils.SaveSlotUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 游戏库（Retra 风格 UI，补丁新增）。仅界面层，不改模拟器内核。
 * 入口：启动直接进入；右上「浏览文件」回到原文件浏览器导入 ROM。
 */
public class GameLibraryActivity extends AppCompatActivity {

    private static final String[] ARCHIVE_EXTS = {"zip", "7z", "rar"};
    // 扫描上限改为可配置（0 = 不限制）；默认放宽，避免大库静默截断
    private int scanMaxFiles = 2000;
    private int scanMaxDepth = 8;
    private int scanMaxArchives = 1000;
    private static final String KEY_SCAN_MAX_FILES = "scan_max_files";
    private static final String KEY_SCAN_MAX_DEPTH = "scan_max_depth";
    private static final String KEY_SCAN_MAX_ARCHIVES = "scan_max_archives";

    private static final String PREF = "gamelib_pref";
    // ---- v17 尺寸 token（全库统一，勿再散写魔法数）----
    private static final int DP_PAGE = 16;      // 页边距
    private static final int DP_GAP_S = 4, DP_GAP_M = 6, DP_GAP_L = 8, DP_GAP_XL = 10;
    private static final int R_CARD = 12, R_PILL = 17;
    private static final int DP_TOUCH = 40;     // 最小点击区
    private static final int DP_TOP_BTN = 36;   // 顶栏圆钮视觉尺寸（v15 定版）
    private static final int DP_CHIP_H = 34;
    private static final int DP_LIST_ROW = 64, DP_LIST_COVER = 48;
    private static final int DP_GRID_COVER_S = 96, DP_GRID_COVER_L = 148;
    private static final int SEARCH_DEBOUNCE_MS = 180;
    private static final String KEY_MODE = "view_mode_v3"; // v15 默认列表，旧视图偏好重置一次 // 0=列表 1=小图标 2=大图标
    private static final String[] VIEW_NAMES = {"列表", "小图标", "大图标"};
    private static final String KEY_SORT = "sort_mode"; // 0=最近玩过 1=最新导入 2=A-Z 3=Z-A
    private static final String KEY_TAB = "tab_mode"; // v23 分类持久化 0全部 1最近玩过 2最新导入 3收藏
    private static final String[] SORT_NAMES = {"最近玩过", "最新导入", "名称 A-Z", "名称 Z-A"};
    private static final String KEY_FAV = "favorites";
    private static final String KEY_HOME_COLLAPSED = "home_collapsed"; // 继续大卡+最近架折叠
    private static final String KEY_FAV_COLLAPSED = "fav_shelf_collapsed"; // 收藏架折叠
    private static final int REQ_PICK_COVER = 7001;
    private static final int REQ_PICK_SKIN = 7002;
    private static final int REQ_PICK_ROM = 7003;

    // 软件主题（节日套）——仅游戏库界面配色，不动模拟器
    private static final String KEY_THEME = "theme";
    private static final String KEY_ONLINE = "online_cover";
    private static final String[] THEME_NAMES = {"米白", "春节", "中秋", "万圣节", "圣诞", "星夜"};
    private static final int THEME_STARLIGHT = 5; // v5 默认主题（未手动选过主题时生效，旧索引不变）
    private int[] themeColors = THEMES[0];
    private int C_BG;
    private int C_CARD;
    private int C_INK;
    private int C_MUTED;
    private int C_ACCENT;
    private int C_CHIP;
    private int C_TRACK;

    // 每套：bg, card, ink, muted, accent, chip, track
    private static final int[][] THEMES = {
            {0xFFF2F0EA, 0xFFFFFFFF, 0xFF1F2321, 0xFF6B6F6A, 0xFFC05B3A, 0xFFE9E5DD, 0xFFF7F5F0}, // 默认
            {0xFFFBEFE9, 0xFFFFF9F5, 0xFF3A1F1B, 0xFF8A6A60, 0xFFC0392B, 0xFFF3D9CF, 0xFFFFF3ED}, // 春节
            {0xFFEEF1F7, 0xFFFFFFFF, 0xFF1E2433, 0xFF64708A, 0xFFB8860B, 0xFFDDE3EF, 0xFFF4F6FB}, // 中秋
            {0xFFF3EDE3, 0xFFFFFDF8, 0xFF2B2118, 0xFF7A6A58, 0xFFD35400, 0xFFEADFCF, 0xFFFAF5EC}, // 万圣节
            {0xFFEDF3EE, 0xFFFFFFFF, 0xFF17251B, 0xFF5C7364, 0xFFB03A2E, 0xFFDCE8DE, 0xFFF4F9F5}, // 圣诞
            {0xFF14142B, 0xFF23234A, 0xFFF2F0FF, 0xFF9A97C7, 0xFFFF7A59, 0xFF2C2C57, 0xFF1B1B3A}  // 星夜（默认）
    };

    private int themeIndex(SharedPreferences sp) {
        int idx = sp.contains(KEY_THEME) ? sp.getInt(KEY_THEME, THEME_STARLIGHT) : THEME_STARLIGHT;
        if (idx < 0 || idx >= THEMES.length) idx = THEME_STARLIGHT;
        return idx;
    }

    private boolean isDarkTheme() {
        int c = C_BG;
        double lum = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c);
        return lum < 110;
    }

    private static int shade(int color, float f) {
        return Color.rgb(Math.min(255, (int) (Color.red(color) * f)),
                Math.min(255, (int) (Color.green(color) * f)),
                Math.min(255, (int) (Color.blue(color) * f)));
    }

    /** 弹窗跟随主题：深色主题用深色对话框，避免白底刺眼。 */
    private AlertDialog.Builder dialogBuilder() {
        int style = isDarkTheme() ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert;
        return new AlertDialog.Builder(this, style);
    }

    private void applyTheme(int idx) {
        if (idx < 0 || idx >= THEMES.length) idx = 0;
        themeColors = THEMES[idx];
        C_BG = themeColors[0];
        C_CARD = themeColors[1];
        C_INK = themeColors[2];
        C_MUTED = themeColors[3];
        C_ACCENT = themeColors[4];
        C_CHIP = themeColors[5];
        C_TRACK = themeColors[6];
    }

    static final class Row {
        String key;   // 稳定键（路径派生），用于收藏等前端数据
        // baseName：文件/压缩包内 ROM 基名，存档(.sav/槽位)/金手指/统计/封面/gamelibName 一律用它，永不加后缀
        String baseName;
        // displayName：列表/详情显示名，重名时带 " (2)" 后缀，仅用于显示与搜索排序
        String displayName;
        String path;
        long total;
        long lastEnd;
        long lastDur;
        boolean hasSave;
        boolean hasCheat;
        boolean missing;
        long size;
        long importTime; // 文件修改时间作导入时间代理
    }

    /** 存档/统计/金手指/封面用的基名（无后缀）。 */
    private static String baseOf(Row r) {
        if (r == null) return "";
        if (r.baseName != null && r.baseName.length() > 0) return r.baseName;
        return r.displayName == null ? "" : r.displayName;
    }

    /** 仅显示用的名字（重名带后缀）。 */
    private static String displayOf(Row r) {
        if (r == null) return "";
        if (r.displayName != null && r.displayName.length() > 0) return r.displayName;
        return r.baseName == null ? "" : r.baseName;
    }

    private final List<Row> allRows = new ArrayList<>();
    private final List<Row> shownRows = new ArrayList<>();
    private static int cacheBudgetBytes() {
        long max = Runtime.getRuntime().maxMemory();
        long b = max / 8L;
        if (b < 16L * 1024 * 1024) b = 16L * 1024 * 1024;
        if (b > 64L * 1024 * 1024) b = 64L * 1024 * 1024;
        return (int) b;
    }

    private final LruCache<String, Bitmap> coverCache = new LruCache<String, Bitmap>(cacheBudgetBytes()) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return value == null ? 0 : value.getByteCount();
        }
    };
    // 有界队列：快速滚动时丢弃最旧的封面任务，避免任务堆积/OOM（Future 不被等待，丢弃无副作用）
    private final ExecutorService coverPool = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<Runnable>(64), new ThreadPoolExecutor.DiscardOldestPolicy());
    private String query = "";
    private int viewMode = 0;   // 0 列表 1 小图标 2 大图标
    private int sortMode = 0;
    private int tab = 0;        // 0 全部 1 最近玩过 2 最新导入 3 收藏
    private boolean scanning = false;
    private Set<String> favorites = new HashSet<>();      // 旧格式：显示名（仅迁移用）
    private Set<String> favKeys = new HashSet<>();        // 新格式：稳定键
    private boolean favMigrated = false;
    private static final String KEY_FAV_KEYS = "favorites_v2";
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final ExecutorService netPool = Executors.newFixedThreadPool(2); // 网络封面专用，避免拖住磁盘解码
    private volatile boolean coverNotifyScheduled = false;
    private volatile int scanToken = 0;
    private final Runnable searchDebounce = new Runnable() {
        @Override public void run() { applyFilter(); }
    };

    private TextView tvTitle;
    private TextView tvSubtitle;
    private TextView tvEmpty;
    private LinearLayout emptyBox;
    private TextView emptyBtn;
    private EditText searchEt;
    private LinearLayout searchBox;
    private TextView searchClearBtn;
    private int emptyAction = 0; // 0导入 1清除搜索 2查看全部 3无
    private int lastSpans = 0;
    private FrameLayout content;
    private LinearLayout homeBox; // v9 一屏首页（继续大卡+横滑架）
    private LibAdapter adapter;
    private final List<TextView> tabViews = new ArrayList<>();

    private Row pendingCoverRow;
    private String pendingCoverPath;      // 随 onSaveInstanceState 保存，重建后按 path 找回 Row（#6）
    private String pendingCoverBaseName;
    private volatile boolean launching = false;   // 防连点重复启动（#1）
    private AlertDialog launchDialog;
    private final ExecutorService launchExec = Executors.newSingleThreadExecutor();
    private final Set<String> coverDirtyBases = new HashSet<>();  // 待局部刷新的封面基名（#7）
    private final Map<String, List<Integer>> shownPosByBase = new HashMap<>();
    private android.app.Dialog currentDetail;
    private Map<String, Row> pathIndex = new HashMap<>();
    // accessOrder LRU，容量 800：超限只淘汰最久未用，不再整表 clear() 导致重复解包（#2）
    private final Map<String, String> archiveGbaCache = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(256, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 800;
                }
            });
    private static final long SCAN_THROTTLE_MS = 30_000L;
    private long lastScanAt = 0L;
    private boolean needsRescan = false;
    private boolean onlineCover = true;
    private int archiveInspections = 0;
    private boolean scanTruncated = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        viewMode = sp.getInt(KEY_MODE, 0);
        if (viewMode < 0 || viewMode > 2) viewMode = 0;
        sortMode = sp.getInt(KEY_SORT, 0);
        if (sortMode < 0 || sortMode > 3) sortMode = 0;
        tab = sp.getInt(KEY_TAB, 0);
        if (tab < 0 || tab > 3) tab = 0;
        favorites = new HashSet<>(sp.getStringSet(KEY_FAV, new HashSet<String>()));
        favKeys = new HashSet<>(sp.getStringSet(KEY_FAV_KEYS, new HashSet<String>()));
        favKeys.remove(null); favKeys.remove(""); // 清理旧版本可能写入的空键
        applyTheme(THEME_STARLIGHT);
        onlineCover = sp.getBoolean(KEY_ONLINE, true);
        List<Row> cached = loadScanCache();
        if (cached != null && !cached.isEmpty()) {
            allRows.addAll(cached);
            migrateFavorites(cached);
        }
        if (savedInstanceState != null) {
            pendingCoverPath = savedInstanceState.getString("pendingCoverPath");
            pendingCoverBaseName = savedInstanceState.getString("pendingCoverBaseName");
            pendingCoverRow = resolvePendingCoverRow();
        }
        buildUi();
        refreshAsync(false);
        // v25 开机引导：只首次，老用户（已有游戏/偏好）默认跳过
        final boolean hasExisting = !allRows.isEmpty()
                || sp.contains(KEY_MODE) || sp.contains(KEY_THEME)
                || sp.contains(KEY_FAV) || sp.contains("pad_fusion")
                || sp.contains("pad_style") || sp.contains("pad_bg");
        getWindow().getDecorView().post(new Runnable() {
            @Override public void run() {
                Onboarding.maybeShow(GameLibraryActivity.this,
                        new Runnable() {
                            @Override public void run() { openBrowser(); }
                        }, hasExisting);
            }
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // 选封面途中旋转/重建/进程被杀后，回来仍能找回目标游戏（#6）
        String path = pendingCoverPath;
        String base = pendingCoverBaseName;
        if (pendingCoverRow != null) {
            if (path == null) path = pendingCoverRow.path;
            if (base == null) base = baseOf(pendingCoverRow);
        }
        if (path != null) outState.putString("pendingCoverPath", path);
        if (base != null) outState.putString("pendingCoverBaseName", base);
    }

    /** 按保存的 path 在当前列表里找回 Row；找不到则用 path+基名拼一个（封面导入只需基名）。 */
    private Row resolvePendingCoverRow() {
        if (pendingCoverRow != null) return pendingCoverRow;
        if (pendingCoverPath != null && pendingCoverPath.length() > 0) {
            for (Row r : allRows) {
                if (pendingCoverPath.equals(r.path)) return r;
            }
            Row r = new Row();
            r.path = pendingCoverPath;
            r.baseName = pendingCoverBaseName == null ? "" : pendingCoverBaseName;
            r.displayName = r.baseName;
            r.key = GameKeys.of(r.path, r.baseName);
            return r;
        }
        return null;
    }

    @Override protected void onResume() {
        super.onResume();
        try {
            CrashLogExporter.exportPending(this);
        } catch (Throwable ignored) {
        }
        // 原版设置杂项页可改视图/排序（StarlightSettings 写同一偏好），回前台重读
        try {
            SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
            int vm = sp.getInt(KEY_MODE, 0);
            if (vm < 0 || vm > 2) vm = 0;
            int sm = sp.getInt(KEY_SORT, 0);
            if (sm < 0 || sm > 3) sm = 0;
            if (vm != viewMode || sm != sortMode) {
                viewMode = vm;
                sortMode = sm;
                installContent();
                applyFilter();
            }
        } catch (Throwable ignored) {
        }
        refreshAsync(needsRescan);
        needsRescan = false;
    }

    @Override protected void onDestroy() {
        try { if (currentDetail != null && currentDetail.isShowing()) currentDetail.dismiss(); } catch (Throwable ignored) {}
        try { if (searchEt != null) searchEt.removeCallbacks(searchDebounce); } catch (Throwable ignored) {}
        try { if (content != null) content.removeCallbacks(coverNotifyRunnable); } catch (Throwable ignored) {}
        scanToken++; // 让在途扫描结果失效
        launching = false;
        try { if (launchDialog != null && launchDialog.isShowing()) launchDialog.dismiss(); } catch (Throwable ignored) {}
        launchExec.shutdownNow();
        bg.shutdownNow();
        netPool.shutdownNow();
        coverPool.shutdownNow();
        coverCache.evictAll(); // 交给 GC，避免回收正在被 View 使用的位图
        super.onDestroy();
    }

    private boolean isFav(Row r) {
        if (r == null) return false;
        boolean byKey = r.key != null && r.key.length() > 0 && favKeys.contains(r.key);
        // 旧收藏按显示名存（可能带重名后缀），基名/显示名任一命中都算
        return byKey || favorites.contains(displayOf(r)) || favorites.contains(baseOf(r));
    }

    private void loadScanLimits() {
        try {
            SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
            scanMaxFiles = sp.getInt(KEY_SCAN_MAX_FILES, 2000);
            scanMaxDepth = sp.getInt(KEY_SCAN_MAX_DEPTH, 8);
            scanMaxArchives = sp.getInt(KEY_SCAN_MAX_ARCHIVES, 1000);
        } catch (Throwable ignored) {
            scanMaxFiles = 2000; scanMaxDepth = 8; scanMaxArchives = 1000;
        }
    }

    /** 旧收藏（按显示名）一次性迁移到稳定键；无法唯一对应的保留原样。 */
    private void migrateFavorites(List<Row> rows) {
        if (favMigrated) return;
        favMigrated = true;
        try {
            SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
            Set<String> keys = new HashSet<>(sp.getStringSet(KEY_FAV_KEYS, new HashSet<String>()));
            if (keys.isEmpty() && !favorites.isEmpty()) {
                for (Row r : rows) {
                    if ((favorites.contains(displayOf(r)) || favorites.contains(baseOf(r)))
                            && r.key != null && r.key.length() > 0) keys.add(r.key);
                }
                keys.remove(null); keys.remove("");
                sp.edit().putStringSet(KEY_FAV_KEYS, keys).apply();
            }
            favKeys = keys;
        } catch (Throwable ignored) {
        }
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable roundStroke(int color, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable g = round(color, radiusDp);
        g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    private GradientDrawable placeholderGradient() {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                isDarkTheme() ? new int[]{0xFF2C2C57, 0xFF4A3A7A, 0xFF8A4A6B}
                        : new int[]{C_CHIP, shade(C_CHIP, 0.88f)});
        g.setCornerRadius(dp(R_CARD));
        return g;
    }

    private GradientDrawable accentGradient(float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{C_ACCENT, isDarkTheme() ? 0xFFFFC65C : shade(C_ACCENT, 0.85f)});
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView circleButton(String glyph, int sizeDp) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTextColor(C_INK);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundStroke(C_CHIP, sizeDp / 2f, shade(C_CHIP, isDarkTheme() ? 1.35f : 0.92f), 1f));
        t.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        t.setLayoutParams(lp);
        return t;
    }

    /** 封面缺失占位首字：按码点取，emoji/代理对不截半。 */
    private static String initialOf(String name) {
        if (name == null) return "\u2605";
        String t = name.trim();
        if (t.isEmpty()) return "\u2605";
        int cp = t.codePointAt(0);
        return new String(Character.toChars(cp));
    }

    private TextView placeholderInitial(int sp) {
        TextView t = new TextView(this);
        t.setTextColor(isDarkTheme() ? Color.argb(210, 242, 240, 255)
                : Color.argb(200, 90, 84, 120));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        return t;
    }

    /** 列数按可用宽度/目标格宽算，横屏/平板自动加密并封顶，旋转后重算。 */
    private int spansForMode() {
        if (viewMode == 0) return 1;
        int wdp = getResources().getConfiguration().screenWidthDp;
        if (wdp <= 0) wdp = 360;
        int avail = Math.max(240, wdp - DP_PAGE * 2);
        if (viewMode == 2) return Math.max(2, Math.min(5, avail / 156));
        return Math.max(wdp < 320 ? 2 : 3, Math.min(6, avail / 104));
    }

    private boolean matchesQuery(Row r) {
        if (query.isEmpty()) return true;
        String hay = (displayOf(r) + " " + baseOf(r)).toLowerCase(Locale.ROOT);
        for (String tok : query.split("\\s+")) {
            if (!tok.isEmpty() && !hay.contains(tok)) return false;
        }
        return true;
    }

    private String sortGlyph() {
        return sortMode == 1 ? "新" : sortMode == 2 ? "A→Z" : sortMode == 3 ? "Z→A" : "↕";
    }

    private void buildUi() {
        FrameLayout rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(C_BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        rootFrame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        int statusBar = 0;
        try {
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) statusBar = getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {
        }
        final int baseTop = statusBar + dp(6);
        root.setPadding(dp(DP_PAGE), baseTop, dp(DP_PAGE), dp(DP_GAP_XL));
        // 手势导航条/刘海：用系统 insets 补上下 padding，避免 dock 被压住
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top = Math.max(baseTop, insets.getSystemWindowInsetTop() + dp(6));
                int bottom = dp(10) + insets.getSystemWindowInsetBottom();
                v.setPadding(dp(DP_PAGE), top, dp(DP_PAGE), bottom);
                return insets;
            }
        });

        // ===== 顶栏 =====
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView searchBtn = circleButton("⌕", DP_TOP_BTN);
        searchBtn.setContentDescription("搜索游戏");
        searchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleSearch(); }
        });
        top.addView(searchBtn);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(10), 0, dp(6), 0);
        tvTitle = new TextView(this);
        tvTitle.setText("星夜掌机");
        tvTitle.setTextColor(C_INK);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(tvTitle);
        tvSubtitle = new TextView(this);
        tvSubtitle.setText("游戏库");
        tvSubtitle.setTextColor(C_MUTED);
        tvSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvSubtitle.setSingleLine(true);
        tvSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(tvSubtitle);
        top.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView importBtn = circleButton("+", DP_TOP_BTN);
        importBtn.setContentDescription("导入游戏");
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openBrowser(); }
        });
        top.addView(importBtn);
        TextView gearBtn = circleButton("\u2699", DP_TOP_BTN);
        gearBtn.setContentDescription("原生设置");
        LinearLayout.LayoutParams gearLp = new LinearLayout.LayoutParams(dp(DP_TOP_BTN), dp(DP_TOP_BTN));
        gearLp.leftMargin = dp(DP_GAP_M);
        gearBtn.setLayoutParams(gearLp);
        gearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { startActivity(new Intent(GameLibraryActivity.this, SettingsActivity.class)); }
                catch (Throwable t) { Toast.makeText(GameLibraryActivity.this, "无法打开设置", Toast.LENGTH_SHORT).show(); }
            }
        });
        top.addView(gearBtn);
        final TextView menuBtn = circleButton("\u22ee", DP_TOP_BTN);
        menuBtn.setContentDescription("视图与排序");
        LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(dp(DP_TOP_BTN), dp(DP_TOP_BTN));
        menuLp.leftMargin = dp(DP_GAP_M);
        menuBtn.setLayoutParams(menuLp);
        menuBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showViewSortMenu(menuBtn); }
        });
        top.addView(menuBtn);
        root.addView(top);

        // ===== 搜索条 =====
        searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setBackground(roundStroke(C_CHIP, R_PILL, shade(C_CHIP, isDarkTheme() ? 1.35f : 0.92f), 1f));
        searchBox.setPadding(dp(14), 0, dp(DP_GAP_S), 0);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setMinimumHeight(dp(44));
        searchBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.topMargin = dp(10);
        searchBox.setLayoutParams(sblp);
        searchEt = new EditText(this);
        searchEt.setHint("搜索游戏名…");
        searchEt.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchEt.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                searchEt.removeCallbacks(searchDebounce); applyFilter();
                InputMethodManager m = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (m != null) m.hideSoftInputFromWindow(searchEt.getWindowToken(), 0);
                return true;
            }
        });
        searchEt.setHintTextColor(C_MUTED);
        searchEt.setTextColor(C_INK);
        searchEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        searchEt.setSingleLine(true);
        searchEt.setBackgroundColor(Color.TRANSPARENT);
        searchBox.addView(searchEt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT)
                        .replaceAll("\\s+", " ");
                if (searchClearBtn != null)
                    searchClearBtn.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                searchEt.removeCallbacks(searchDebounce);
                searchEt.postDelayed(searchDebounce, SEARCH_DEBOUNCE_MS);
            }
        });
        searchClearBtn = new TextView(this);
        searchClearBtn.setText("×");
        searchClearBtn.setContentDescription("清除搜索");
        searchClearBtn.setTextColor(C_MUTED);
        searchClearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        searchClearBtn.setGravity(Gravity.CENTER);
        searchClearBtn.setVisibility(View.GONE);
        searchClearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearSearch(true); }
        });
        searchBox.addView(searchClearBtn,
                new LinearLayout.LayoutParams(dp(DP_TOUCH), dp(DP_TOUCH)));
        root.addView(searchBox);

        // ===== 分类 chip =====
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setPadding(0, dp(10), 0, dp(6));
        addTabChip(chipRow, "全部", 0);
        addTabChip(chipRow, "最近玩过", 1);
        addTabChip(chipRow, "最新导入", 2);
        addTabChip(chipRow, "收藏", 3);
        root.addView(chipRow);

        // ===== v9 一屏首页：继续游戏大卡 + 最近/收藏横滑架 =====
        homeBox = new LinearLayout(this);
        homeBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(homeBox);

        // ===== 内容 =====
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        emptyBox = new LinearLayout(this);
        emptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyBox.setGravity(Gravity.CENTER);
        emptyBox.setVisibility(View.GONE);
        StarfieldView art = new StarfieldView(this, true);
        emptyBox.addView(art, new LinearLayout.LayoutParams(dp(240), dp(168)));
        tvEmpty = new TextView(this);
        tvEmpty.setTextColor(C_MUTED);
        tvEmpty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvEmpty.setGravity(Gravity.CENTER);
        tvEmpty.setLineSpacing(dp(4), 1f);
        tvEmpty.setPadding(dp(24), dp(10), dp(24), dp(16));
        emptyBox.addView(tvEmpty);
        emptyBtn = new TextView(this);
        emptyBtn.setText("＋  导入 ROM");
        emptyBtn.setTextColor(Color.WHITE);
        emptyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        emptyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        emptyBtn.setGravity(Gravity.CENTER);
        emptyBtn.setPadding(dp(28), dp(13), dp(28), dp(13));
        emptyBtn.setBackground(accentGradient(24));
        emptyBtn.setElevation(dp(3));
        emptyBtn.setMinimumHeight(dp(48));
        emptyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (emptyAction == 1) { clearSearch(true); }
                else if (emptyAction == 2) { tab = 0; getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt(KEY_TAB, 0).apply(); updateTabStyles(); applyFilter(); }
                else if (emptyAction == 0) { openBrowser(); }
            }
        });
        emptyBox.addView(emptyBtn);
        root.addView(emptyBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // v15：只留分类胶囊一套导航，删底栏/FAB（与顶栏重复）

        setContentView(rootFrame);
        try {
            getWindow().setStatusBarColor(C_BG);
            getWindow().setNavigationBarColor(C_BG);
            if (Build.VERSION.SDK_INT >= 23 && !isDarkTheme()) {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        } catch (Throwable ignored) {
        }
        installContent();
        updateTabStyles();
    }

    private void addTabChip(LinearLayout parent, String text, final int idx) {
        final TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setPadding(dp(4), dp(6), dp(4), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(DP_CHIP_H), 1f);
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                tab = idx;
                getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt(KEY_TAB, tab).apply();
                updateTabStyles();
                applyFilter();
            }
        });
        tabViews.add(chip);
        parent.addView(chip);
    }

    private void updateTabStyles() {
        for (int i = 0; i < tabViews.size(); i++) {
            TextView c = tabViews.get(i);
            if (i == tab) {
                c.setTextColor(Color.WHITE);
                c.setTypeface(Typeface.DEFAULT_BOLD);
                c.setBackground(accentGradient(R_PILL));
            } else {
                c.setTextColor(C_MUTED);
                c.setTypeface(Typeface.DEFAULT);
                c.setBackground(roundStroke(C_CHIP, R_PILL, shade(C_CHIP, isDarkTheme() ? 1.35f : 0.92f), 1f));
            }
        }
    }

    /** 右上角溢出菜单：只管视图/排序显示选项，设置只有原生一套。
     *  按键2.5D开关已并入原版一级菜单「星夜功能」，此处不再重复。 */
    private void showViewSortMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        android.view.Menu menu = pm.getMenu();
        for (int i = 0; i < VIEW_NAMES.length; i++) {
            android.view.MenuItem it = menu.add(1, 100 + i, i, "视图：" + VIEW_NAMES[i]);
            it.setCheckable(true);
            it.setChecked(viewMode == i);
        }
        menu.setGroupCheckable(1, true, true);
        for (int i = 0; i < SORT_NAMES.length; i++) {
            android.view.MenuItem it = menu.add(2, 200 + i, 10 + i, "排序：" + SORT_NAMES[i]);
            it.setCheckable(true);
            it.setChecked(sortMode == i);
        }
        menu.setGroupCheckable(2, true, true);
        menu.add(3, 300, 20, "游玩统计");
        menu.add(3, 301, 21, "开机引导");
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem item) {
                int id = item.getItemId();
                if (id >= 100 && id < 103) {
                    viewMode = id - 100;
                    getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt(KEY_MODE, viewMode).apply();
                    installContent();
                    return true;
                }
                if (id >= 200 && id < 204) {
                    sortMode = id - 200;
                    getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt(KEY_SORT, sortMode).apply();
                    applyFilter();
                    return true;
                }
                if (id == 300) {
                    showStats();
                    return true;
                }
                if (id == 301) {
                    Onboarding.showAgain(GameLibraryActivity.this,
                            new Runnable() {
                                @Override public void run() { openBrowser(); }
                            });
                    return true;
                }
                return false;
            }
        });
        pm.show();
    }

    // ---------------- v23 游玩统计总览（蓝图 §2.1/§5：⋮ 菜单入口，只做总览一页） ----------------
    // 形态：全屏 Dialog（改包无法新增 Activity 注册；不动游戏库视图状态，返回键关闭）。
    // 数据：allRows 快照，口径与副标题一致（总数=allRows.size()）；排行/最近只算有记录的。
    // 文案：七牛云拟稿，协调员取舍（标题与入口同名「游玩统计」）。

    private TextView statsText(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private View statsDivider() {
        View v = new View(this);
        v.setBackgroundColor(C_TRACK);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    private LinearLayout statsOverviewCol(String value, String label, int valueColor) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        TextView v = statsText(value, 18, valueColor, true);
        v.setGravity(Gravity.CENTER);
        v.setSingleLine(true);
        col.addView(v);
        TextView l = statsText(label, 12, C_MUTED, false);
        l.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(4);
        col.addView(l, llp);
        return col;
    }

    private TextView statsSectionTitle(String text) {
        TextView t = statsText(text, 14, C_INK, true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lp.topMargin = dp(16);
        t.setLayoutParams(lp);
        return t;
    }

    private void showStats() {
        final List<Row> rows = new ArrayList<>(allRows);
        long totalMs = 0;
        int played = 0;
        List<Row> ranked = new ArrayList<>();
        List<Row> recent = new ArrayList<>();
        for (Row r : rows) {
            if (r.total > 0) { totalMs += r.total; played++; ranked.add(r); }
            if (r.lastEnd > 0) recent.add(r);
        }
        Collections.sort(ranked, new Comparator<Row>() {
            @Override public int compare(Row a, Row b) { return Long.compare(b.total, a.total); }
        });
        Collections.sort(recent, new Comparator<Row>() {
            @Override public int compare(Row a, Row b) { return Long.compare(b.lastEnd, a.lastEnd); }
        });
        if (ranked.size() > 10) ranked = ranked.subList(0, 10);
        if (recent.size() > 5) recent = recent.subList(0, 5);

        final android.app.Dialog dlg = new android.app.Dialog(this,
                android.R.style.Theme_Material_NoActionBar);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);
        int statusBar = 0;
        try {
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) statusBar = getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {
        }
        root.setPadding(dp(DP_PAGE), statusBar + dp(8), dp(DP_PAGE), dp(16));

        // 顶栏 56dp：返回（40dp 点击区）+ 标题 18sp
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        TextView back = circleButton("‹", DP_TOUCH);
        back.setContentDescription("返回游戏库");
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        header.addView(back);
        TextView title = statsText("游玩统计", 18, C_INK, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        header.addView(title, tlp);
        root.addView(header);
        root.addView(statsDivider());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false); // 防滚动条压住右侧时长/卡片边缘
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(16), 0, dp(16));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (rows.isEmpty()) {
            // 真·空库：主/副文案 + 导入按钮（48dp 主要按钮）
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(24), dp(48), dp(24), dp(24));
            TextView main = statsText("还没有游戏呢", 14, C_INK, true);
            main.setGravity(Gravity.CENTER);
            empty.addView(main);
            TextView sub = statsText("去添加几款，星夜才刚开始", 12, C_MUTED, false);
            sub.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(8);
            empty.addView(sub, slp);
            TextView btn = statsText("＋  导入 ROM", 14, Color.WHITE, true);
            btn.setGravity(Gravity.CENTER);
            btn.setMinHeight(dp(48));
            btn.setPadding(dp(24), dp(12), dp(24), dp(12));
            btn.setBackground(accentGradient(12));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dp(24);
            btn.setLayoutParams(blp);
            btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { dlg.dismiss(); openBrowser(); }
            });
            empty.addView(btn);
            body.addView(empty);
        } else {
            // 概览卡：库中游戏 / 累计时长 / 已玩过（等宽三列，列间 8dp）
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setBackground(round(C_CARD, 12));
            card.setPadding(dp(16), dp(16), dp(16), dp(16));
            LinearLayout c1 = statsOverviewCol(String.valueOf(rows.size()), "库中游戏", C_ACCENT);
            LinearLayout c2 = statsOverviewCol(totalMs > 0 ? fmtDur(totalMs) : "0分", "累计时长", C_ACCENT);
            LinearLayout c3 = statsOverviewCol(played + " / " + rows.size(), "已玩过", C_INK);
            LinearLayout.LayoutParams w1 = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            LinearLayout.LayoutParams w2 = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            w2.leftMargin = dp(8); w2.rightMargin = dp(8);
            LinearLayout.LayoutParams w3 = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            card.addView(c1, w1);
            card.addView(c2, w2);
            card.addView(c3, w3);
            body.addView(card);

            if (played == 0) {
                // 有游戏未玩过：概览照常，下方一句提示，不藏总数
                TextView hint = statsText("游戏都在等着，挑一款开始吧", 14, C_MUTED, false);
                hint.setGravity(Gravity.CENTER);
                hint.setPadding(dp(24), dp(32), dp(24), dp(24));
                body.addView(hint);
            } else {
                // 时长排行 Top10：64dp 行，名次徽章 + 名称/比例条 + 时长
                body.addView(statsSectionTitle("时长排行"));
                long maxTotal = ranked.isEmpty() ? 1 : Math.max(1, ranked.get(0).total);
                for (int i = 0; i < ranked.size(); i++) {
                    Row r = ranked.get(i);
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
                    TextView badge = statsText(String.valueOf(i + 1), 12,
                            i == 0 ? Color.WHITE : C_INK, true);
                    badge.setGravity(Gravity.CENTER);
                    badge.setBackground(round(i == 0 ? C_ACCENT : C_CHIP, 12));
                    row.addView(badge, new LinearLayout.LayoutParams(dp(24), dp(24)));
                    LinearLayout mid = new LinearLayout(this);
                    mid.setOrientation(LinearLayout.VERTICAL);
                    TextView name = statsText(displayOf(r), 14, C_INK, false);
                    name.setSingleLine(true);
                    name.setEllipsize(TextUtils.TruncateAt.END);
                    mid.addView(name);
                    // 比例条：轨道 C_TRACK + 填充 C_ACCENT，权重分宽，纯布局无自定义 View
                    FrameLayout barBox = new FrameLayout(this);
                    View track = new View(this);
                    track.setBackground(round(C_TRACK, 2));
                    barBox.addView(track, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));
                    float frac = Math.max(0.02f, (float) r.total / (float) maxTotal);
                    LinearLayout barRow = new LinearLayout(this);
                    barRow.setOrientation(LinearLayout.HORIZONTAL);
                    View fill = new View(this);
                    fill.setBackground(round(C_ACCENT, 2));
                    barRow.addView(fill, new LinearLayout.LayoutParams(0, dp(4), frac));
                    barRow.addView(new View(this),
                            new LinearLayout.LayoutParams(0, dp(4), 1f - frac));
                    barBox.addView(barRow, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));
                    LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
                    barLp.topMargin = dp(8);
                    mid.addView(barBox, barLp);
                    LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    midLp.leftMargin = dp(12);
                    midLp.rightMargin = dp(12);
                    row.addView(mid, midLp);
                    TextView dur = statsText(fmtDur(r.total), 12, C_MUTED, false);
                    dur.setSingleLine(true);
                    row.addView(dur);
                    body.addView(row);
                    if (i < ranked.size() - 1) body.addView(statsDivider());
                }
                // 最近在玩 Top5：64dp 行，名称 + 上次时间/时长
                body.addView(statsSectionTitle("最近在玩"));
                for (int i = 0; i < recent.size(); i++) {
                    Row r = recent.get(i);
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
                    TextView name = statsText(displayOf(r), 14, C_INK, false);
                    name.setSingleLine(true);
                    name.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(name);
                    TextView sub = statsText(fmtWhen(r.lastEnd)
                            + (r.lastDur > 0 ? " · 上次玩了 " + fmtDur(r.lastDur) : ""),
                            12, C_MUTED, false);
                    sub.setSingleLine(true);
                    LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    subLp.topMargin = dp(4);
                    row.addView(sub, subLp);
                    body.addView(row);
                    if (i < recent.size() - 1) body.addView(statsDivider());
                }
            }
        }

        dlg.setContentView(root);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            w.setBackgroundDrawable(round(C_BG, 0));
            w.setStatusBarColor(C_BG);
            w.setNavigationBarColor(C_BG);
        }
        dlg.show();
    }

    private void clearSearch(boolean refocus) {
        if (searchEt == null) return;
        searchEt.removeCallbacks(searchDebounce);
        query = "";
        searchEt.setText("");
        if (searchClearBtn != null) searchClearBtn.setVisibility(View.GONE);
        applyFilter();
        if (refocus) searchEt.requestFocus();
    }

    @Override public void onBackPressed() {
        if (searchBox != null && searchBox.getVisibility() == View.VISIBLE) {
            toggleSearch();
            return;
        }
        super.onBackPressed();
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 横竖屏/分屏：列数变化才重装内容区，避免旋转后列数停在旧值
        if (viewMode > 0 && spansForMode() != lastSpans) installContent();
        else applyFilter();
    }

    private void toggleSearch() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (searchBox.getVisibility() == View.VISIBLE) {
            searchBox.setVisibility(View.GONE);
            searchEt.setText("");
            query = "";
            if (imm != null) imm.hideSoftInputFromWindow(searchEt.getWindowToken(), 0);
            searchEt.clearFocus();
            applyFilter();
        } else {
            searchBox.setVisibility(View.VISIBLE);
            searchEt.post(new Runnable() {
                @Override public void run() {
                    searchEt.requestFocus();
                    InputMethodManager m = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (m != null) m.showSoftInput(searchEt, InputMethodManager.SHOW_IMPLICIT);
                }
            });
        }
    }

    /** 手动导入：用户自己选游戏文件，不扫描手机（避免非游戏 GBA 文件入库）。 */
    private void openBrowser() {
        needsRescan = true;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_PICK_ROM);
        } catch (Throwable t) {
            Toast.makeText(this, "打开文件选择失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private String queryDisplayName(Uri uri) {
        android.database.Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Throwable ignored) {
        } finally { if (c != null) c.close(); }
        return null;
    }

    /** 返回 {成功, 重复跳过, 不支持跳过, 失败}；重名不覆盖，避免静默盖掉已有游戏。 */
    private int[] importPickedRoms(final java.util.List<Uri> uris) {
        int ok = 0, dup = 0, skip = 0, fail = 0;
        File dir = getExternalFilesDir("roms");
        if (dir == null) dir = new File(getFilesDir(), "roms");
        if (!dir.exists()) dir.mkdirs();
        for (Uri uri : uris) {
            try {
                String raw = queryDisplayName(uri);
                if (raw == null || raw.length() == 0) { fail++; continue; }
                String name = new File(raw).getName();
                String ext = extOf(name);
                if (!"gba".equals(ext) && !isArchiveExt(ext)) { skip++; continue; }
                File dst = new File(dir, name);
                if (dst.exists()) { dup++; continue; }
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) { fail++; continue; }
                java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.close(); in.close();
                if (dst.length() == 0) { dst.delete(); fail++; continue; }
                dst.setLastModified(System.currentTimeMillis());
                ok++;
            } catch (Throwable t) { fail++; android.util.Log.e("gamelib", "import fail", t); }
        }
        return new int[]{ok, dup, skip, fail};
    }

    private void installContent() {
        if (content == null) return;
        content.removeAllViews();
        final RecyclerView rv = new RecyclerView(this);
        rv.setClipToPadding(false);
        rv.setPadding(0, dp(2), 0, dp(6));
        if (viewMode == 0) {
            rv.setLayoutManager(new LinearLayoutManager(this));
        } else {
            lastSpans = spansForMode();
            rv.setLayoutManager(new GridLayoutManager(this, lastSpans));
        }
        adapter = new LibAdapter(viewMode);
        rv.setAdapter(adapter);
        final GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                View c = rv.findChildViewUnder(e.getX(), e.getY());
                if (c != null) {
                    int pos = rv.getChildAdapterPosition(c);
                    if (pos >= 0 && pos < shownRows.size()) showDetail(shownRows.get(pos));
                }
                return true;
            }
            @Override public void onLongPress(MotionEvent e) {
                View c = rv.findChildViewUnder(e.getX(), e.getY());
                if (c != null) {
                    int pos = rv.getChildAdapterPosition(c);
                    if (pos >= 0 && pos < shownRows.size()) showCoverMenu(shownRows.get(pos));
                }
            }
        });
        rv.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            @Override public boolean onInterceptTouchEvent(RecyclerView r, MotionEvent e) {
                gd.onTouchEvent(e);
                return false;
            }
        });
        content.addView(rv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        applyFilter();
    }

    private void applyFilter() {
        shownRows.clear();
        for (Row r : allRows) {
            if (tab == 1 && r.lastEnd <= 0) continue;
            if (tab == 3 && !isFav(r)) continue;
            if (matchesQuery(r)) {
                shownRows.add(r);
            }
        }
        Collections.sort(shownRows, new Comparator<Row>() {
            @Override public int compare(Row a, Row b) {
                if (tab == 2) return Long.compare(b.importTime, a.importTime);
                if (sortMode == 1) return Long.compare(b.importTime, a.importTime);
                if (sortMode == 2) return displayOf(a).compareToIgnoreCase(displayOf(b));
                if (sortMode == 3) return displayOf(b).compareToIgnoreCase(displayOf(a));
                boolean pa = a.lastEnd > 0, pb = b.lastEnd > 0;
                if (pa != pb) return pa ? -1 : 1;
                if (pa && pb) return Long.compare(b.lastEnd, a.lastEnd);
                return displayOf(a).compareToIgnoreCase(displayOf(b));
            }
        });
        // 重建 基名→位置 映射，供封面局部刷新 notifyItemChanged 用（#7）
        shownPosByBase.clear();
        for (int i = 0; i < shownRows.size(); i++) {
            String b = baseOf(shownRows.get(i));
            List<Integer> ps = shownPosByBase.get(b);
            if (ps == null) { ps = new ArrayList<>(); shownPosByBase.put(b, ps); }
            ps.add(i);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        if (tvSubtitle != null) {
            tvSubtitle.setText(scanning ? "扫描中…"
                    : query.isEmpty() ? allRows.size() + " 款游戏"
                    : "找到 " + shownRows.size() + " 款 · 共 " + allRows.size() + " 款");
        }
        if (emptyBox != null) {
            if (allRows.isEmpty() && scanning) {
                emptyBox.setVisibility(View.VISIBLE);
                if (content != null) content.setVisibility(View.GONE);
                tvEmpty.setText("正在整理游戏库…");
                emptyAction = 3;
                emptyBtn.setVisibility(View.GONE);
            } else if (allRows.isEmpty()) {
                emptyBox.setVisibility(View.VISIBLE);
                if (content != null) content.setVisibility(View.GONE);
                tvEmpty.setText("星空下还没有游戏\n点下面导入 .gba / .zip / .7z / .rar\n导入后会出现在这里，开始冒险吧");
                emptyAction = 0;
                emptyBtn.setText("＋  导入 ROM");
                emptyBtn.setVisibility(View.VISIBLE);
            } else if (shownRows.isEmpty()) {
                emptyBox.setVisibility(View.VISIBLE);
                if (content != null) content.setVisibility(View.GONE);
                if (!query.isEmpty()) {
                    String q = query.length() > 20 ? query.substring(0, 20) + "…" : query;
                    tvEmpty.setText("没有找到「" + q + "」\n换个关键词，或清除搜索看全部");
                    emptyAction = 1;
                    emptyBtn.setText("清除搜索");
                } else if (tab == 1) {
                    tvEmpty.setText("还没玩过任何游戏\n去「全部」挑一款开始吧");
                    emptyAction = 2;
                    emptyBtn.setText("查看全部");
                } else if (tab == 3) {
                    tvEmpty.setText("还没有收藏的游戏\n在详情页点 ♡ 就能收藏");
                    emptyAction = 2;
                    emptyBtn.setText("查看全部");
                } else {
                    tvEmpty.setText("这里暂时没有游戏");
                    emptyAction = 2;
                    emptyBtn.setText("查看全部");
                }
                emptyBtn.setVisibility(View.VISIBLE);
            } else {
                emptyBox.setVisibility(View.GONE);
                if (content != null) content.setVisibility(View.VISIBLE);
            }
        }
        rebuildHome();
    }


    // ---------------- v9 一屏首页 ----------------

    /** 最近玩过紧凑横条：全部页顶部快速找回，单行等宽小卡。 */
    private void rebuildHome() {
        if (homeBox == null) return;
        boolean show = tab == 0 && query.length() == 0 && allRows.size() > 6; // 游戏少时不与网格重复
        homeBox.setVisibility(show ? View.VISIBLE : View.GONE);
        homeBox.removeAllViews();
        if (!show) return;
        List<Row> recent = new ArrayList<>();
        for (Row r : allRows) if (r.lastEnd > 0) recent.add(r);
        if (recent.isEmpty()) { homeBox.setVisibility(View.GONE); return; }
        Collections.sort(recent, new Comparator<Row>() {
            @Override public int compare(Row x, Row y) { return Long.compare(y.lastEnd, x.lastEnd); }
        });
        TextView t = new TextView(this);
        t.setText("最近玩过");
        t.setTextColor(C_INK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(2), dp(2), 0, dp(6));
        homeBox.addView(t);
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        int count = Math.min(recent.size(), 12);
        for (int i = 0; i < count; i++) {
            final Row r = recent.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            FrameLayout coverWrap = new FrameLayout(this);
            coverWrap.setBackground(placeholderGradient());
            coverWrap.setClipToOutline(true);
            final ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            coverWrap.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView ini = placeholderInitial(22);
            ini.setText(initialOf(displayOf(r)));
            coverWrap.addView(ini, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            bindCover(iv, ini, baseOf(r), 240);
            card.addView(coverWrap, new LinearLayout.LayoutParams(dp(72), dp(54)));
            TextView name = new TextView(this);
            name.setText(displayOf(r));
            name.setTextColor(C_INK);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(0, dp(4), 0, 0);
            card.addView(name, new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView when = new TextView(this);
            when.setText(fmtWhen(r.lastEnd));
            when.setTextColor(C_MUTED);
            when.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            when.setSingleLine(true);
            when.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(when, new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT));
            card.setClickable(true);
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { launch(r); }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(10);
            clp.bottomMargin = dp(8);
            strip.addView(card, clp);
        }
        hsv.addView(strip);
        homeBox.addView(hsv);
    }

    private boolean prefBool(String key) {
        return getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(key, false);
    }

    private boolean homeAnimating = false;

    /** 折叠/展开切换：持久化 + 简单高度/淡入动画，动画中防重复点击。 */
    private void toggleCollapsed(final String key) {
        if (homeAnimating || homeBox == null) return;
        final boolean collapsing = !prefBool(key);
        if (!collapsing || homeBox.getHeight() <= 0) {
            getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(key, collapsing).apply();
            rebuildHome();
            homeBox.setAlpha(0f);
            homeBox.setTranslationY(-dp(8));
            homeBox.animate().alpha(1f).translationY(0f).setDuration(200).start();
            return;
        }
        homeAnimating = true;
        final int startH = homeBox.getHeight();
        final int endH = dp(56);
        ValueAnimator anim = ValueAnimator.ofInt(startH, endH);
        anim.setDuration(200);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                ViewGroup.LayoutParams lp = homeBox.getLayoutParams();
                lp.height = (Integer) a.getAnimatedValue();
                homeBox.setLayoutParams(lp);
                homeBox.setAlpha(1f - 0.7f * a.getAnimatedFraction());
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(key, true).apply();
                ViewGroup.LayoutParams lp = homeBox.getLayoutParams();
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                homeBox.setLayoutParams(lp);
                rebuildHome();
                homeBox.setAlpha(0.3f);
                homeBox.animate().alpha(1f).setDuration(150).start();
                homeAnimating = false;
            }
        });
        anim.start();
    }

    /** 纯图标折叠按钮，大热区。collapsed=true 显示 ▼（点展开），否则 ▲（点收起）。 */
    private TextView collapseButton(boolean collapsed, final String key, String desc) {
        TextView b = new TextView(this);
        b.setText(collapsed ? "▼" : "▲");
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(C_INK);
        b.setGravity(Gravity.CENTER);
        b.setContentDescription(desc);
        b.setBackground(round(Color.argb(170, Color.red(C_BG), Color.green(C_BG), Color.blue(C_BG)), 22));
        b.setClickable(true);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleCollapsed(key); }
        });
        return b;
    }

    /** 收起态紧凑条：点条进游戏，右侧 ▼ 展开。 */
    private View compactContinueBar(final Row r) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(round(C_CARD, 18));
        bar.setElevation(dp(2));
        bar.setPadding(dp(16), dp(4), dp(6), dp(4));
        TextView t = new TextView(this);
        t.setText("▶ 继续游戏 · " + displayOf(r));
        t.setTextColor(C_INK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launch(r); }
        });
        bar.addView(t, new LinearLayout.LayoutParams(0, dp(44), 1f));
        bar.addView(collapseButton(true, KEY_HOME_COLLAPSED, "expand_home"),
                new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        bar.setLayoutParams(lp);
        return bar;
    }

    private View continueCard(final Row r) {
        FrameLayout card = new FrameLayout(this);
        card.setBackground(round(C_CARD, 22));
        card.setElevation(dp(3));
        // 背景图铺满整卡并裁圆角（v9 背景只占右半、左侧空白）
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(22));
            }
        });
        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launch(r); }
        });
        final ImageView bgIv = new ImageView(this);
        bgIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(bgIv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 渐变遮罩：左深右浅，文字压在遮罩上保证可读
        View shadeView = new View(this);
        int sr = Color.red(C_BG), sg = Color.green(C_BG), sb = Color.blue(C_BG);
        GradientDrawable shadeGrad = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.argb(245, sr, sg, sb), Color.argb(190, sr, sg, sb),
                        Color.argb(70, sr, sg, sb)});
        shadeView.setBackground(shadeGrad);
        card.addView(shadeView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 背景优先最新存档截图，其次封面
        coverPool.submit(new Runnable() {
            @Override public void run() {
                Bitmap bmp = null;
                try {
                    List<SaveSlot> slots = SaveSlotUtils.loadLocalSaveSlots(baseOf(r));
                    SaveSlot best = null;
                    long bestT = -1;
                    if (slots != null) {
                        for (SaveSlot slot : slots) {
                            if (slot == null || slot.isEmpty() || slot.file == null) continue;
                            long t = metaTime(slot);
                            if (t > bestT) { bestT = t; best = slot; }
                        }
                    }
                    if (best != null) bmp = SaveSlotUtils.loadGameScreenshot(best.file);
                } catch (Throwable ignored) {
                }
                if (bmp == null) bmp = CoverStore.load(GameLibraryActivity.this, baseOf(r), 640);
                final Bitmap fb = bmp;
                if (fb != null) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isFinishing() && !isDestroyed()) bgIv.setImageBitmap(fb);
                        }
                    });
                }
            }
        });
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(18), dp(14), dp(18), dp(14));
        TextView label = new TextView(this);
        label.setText("▶ 继续游戏");
        label.setTextColor(C_ACCENT);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(label);
        TextView name = new TextView(this);
        name.setText(displayOf(r));
        name.setTextColor(C_INK);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);
        TextView meta = new TextView(this);
        meta.setText("最近 " + fmtWhen(r.lastEnd) + " · 累计 " + fmtDur(r.total) + " · 点卡片直接进游戏");
        meta.setTextColor(C_MUTED);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        texts.addView(meta);
        card.addView(texts, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        FrameLayout.LayoutParams btnLp = new FrameLayout.LayoutParams(dp(44), dp(44),
                Gravity.TOP | Gravity.END);
        btnLp.topMargin = dp(8);
        btnLp.rightMargin = dp(8);
        card.addView(collapseButton(false, KEY_HOME_COLLAPSED, "collapse_home"), btnLp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
        lp.bottomMargin = dp(6);
        card.setLayoutParams(lp);
        return card;
    }

    /** prefKey 非空时标题行右侧带独立折叠按钮（收藏架）；为空跟随大卡整体折叠（最近架）。 */
    private View shelf(String title, List<Row> rows, String prefKey) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        boolean collapsed = prefKey != null && prefBool(prefKey);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(C_INK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(10), 0, dp(8));
        header.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (prefKey != null) {
            header.addView(collapseButton(collapsed, prefKey,
                    collapsed ? "expand_fav" : "collapse_fav"),
                    new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        box.addView(header);
        if (collapsed) return box;
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        int count = Math.min(rows.size(), 12);
        for (int i = 0; i < count; i++) {
            final Row r = rows.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            FrameLayout coverWrap = new FrameLayout(this);
            coverWrap.setBackground(placeholderGradient());
            final ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            coverWrap.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView ini = placeholderInitial(26);
            ini.setText(initialOf(displayOf(r)));
            coverWrap.addView(ini, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            bindCover(iv, ini, baseOf(r), 320);
            card.addView(coverWrap, new LinearLayout.LayoutParams(dp(84), dp(112)));
            TextView name = new TextView(this);
            name.setText(displayOf(r));
            name.setTextColor(C_INK);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(0, dp(5), 0, 0);
            card.addView(name, new LinearLayout.LayoutParams(dp(84),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            card.setClickable(true);
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { launch(r); }
            });
            card.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { showDetail(r); return true; }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(10);
            strip.addView(card, clp);
        }
        hsv.addView(strip);
        box.addView(hsv);
        return box;
    }

    private void refreshAsync(final boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastScanAt < SCAN_THROTTLE_MS && !allRows.isEmpty()) {
            refreshStatsOnly();
            return;
        }
        if (scanning && !force) return;
        scanning = true;
        final int token = ++scanToken;
        if (emptyBox != null && allRows.isEmpty()) {
            emptyBox.setVisibility(View.VISIBLE);
            if (content != null) content.setVisibility(View.GONE);
            tvEmpty.setText("正在扫描游戏…");
            emptyBtn.setVisibility(View.GONE);
        }
        scanTruncated = false;
        archiveInspections = 0;
        bg.execute(new Runnable() {
            @Override public void run() {
                final List<Row> result = buildRows();
                final boolean truncated = scanTruncated;
                saveScanCache(result); // 后台线程写盘+fsync，不卡 UI
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (token != scanToken) return; // 旧扫描结果丢弃
                        scanning = false;
                        lastScanAt = System.currentTimeMillis();
                        allRows.clear();
                        allRows.addAll(result);
                        migrateFavorites(result);
                        applyFilter();
                        if (truncated) {
                            Toast.makeText(GameLibraryActivity.this, "文件较多：仅扫描前 " + scanMaxFiles + " 个游戏（可在设置里调整上限）", Toast.LENGTH_LONG).show();
                        }
                        fetchOnlineCoversAsync(result);
                    }
                });
            }
        });
    }

    /** 只刷新计时数据，不重扫文件（从游戏返回时用）。 */
    private void refreshStatsOnly() {
        final List<Row> snapshot = new ArrayList<>(allRows);
        bg.execute(new Runnable() {
            @Override public void run() {
                final java.util.Map<String, long[]> upd = new HashMap<>();
                try {
                    JSONObject root = GameLibStats.loadAll(GameLibraryActivity.this);
                    JSONObject games = root.optJSONObject("games");
                    if (games == null) return;
                    for (Row r : snapshot) {
                        JSONObject g = games.optJSONObject(baseOf(r));
                        if (g == null) continue;
                        long t = g.optLong("total", 0L);
                        long le = g.optLong("lastEnd", 0L);
                        long ld = g.optLong("lastDur", 0L);
                        upd.put(baseOf(r), new long[]{t, le, ld});
                    }
                } catch (Throwable ignored) {
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        for (Row r : allRows) {
                            long[] v = upd.get(baseOf(r));
                            if (v == null) continue;
                            if (v[1] > r.lastEnd) { r.lastEnd = v[1]; r.lastDur = v[2]; }
                            if (v[0] > r.total) r.total = v[0];
                        }
                        applyFilter();
                    }
                });
            }
        });
    }

    private List<Row> loadScanCache() {
        try {
            File f = new File(getFilesDir(), "gamelib_scan.json");
            if (!f.exists() || f.length() == 0) return null;
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int off = 0, n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            in.close();
            JSONArray arr = new JSONArray(new String(buf, 0, off, "UTF-8"));
            List<Row> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Row r = new Row();
                r.baseName = o.optString("n", "");
                r.displayName = o.optString("d", r.baseName);
                r.path = o.optString("p", "");
                r.size = o.optLong("s", 0L);
                r.importTime = o.optLong("t", 0L);
                r.missing = o.optInt("m", 0) == 1;
                if (r.baseName.length() > 0 && r.path.length() > 0) {
                    r.key = GameKeys.of(r.path, r.baseName);
                    out.add(r);
                }
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private void saveScanCache(List<Row> rows) {
        try {
            JSONArray arr = new JSONArray();
            for (Row r : rows) {
                JSONObject o = new JSONObject();
                o.put("n", baseOf(r));
                o.put("d", displayOf(r));
                o.put("p", r.path);
                o.put("s", r.size);
                o.put("t", r.importTime);
                if (r.missing) o.put("m", 1);
                arr.put(o);
            }
            File f = new File(getFilesDir(), "gamelib_scan.json");
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(arr.toString().getBytes("UTF-8"));
            out.getFD().sync();
            out.close();
            if (f.exists()) f.delete();
            tmp.renameTo(f);
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 详情页 ----------------

    private void showDetail(final Row r) {
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(round(C_CARD, 26));
        sheet.setPadding(dp(18), dp(18), dp(18), dp(18));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);

        FrameLayout coverWrap = new FrameLayout(this);
        coverWrap.setBackground(placeholderGradient());
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap b = coverCache.get(baseOf(r));
        if (b != null) {
            iv.setImageBitmap(b);
        } else {
            iv.setImageDrawable(null);
            coverPool.submit(new Runnable() {
                @Override public void run() {
                    final Bitmap bb = CoverStore.load(GameLibraryActivity.this, baseOf(r), 480);
                    if (bb != null) {
                        coverCache.put(baseOf(r), bb);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!isFinishing() && !isDestroyed()) iv.setImageBitmap(bb);
                            }
                        });
                    }
                }
            });
        }
        coverWrap.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(126), dp(170));
        clp.rightMargin = dp(16);
        top.addView(coverWrap, clp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(displayOf(r));
        name.setTextColor(C_INK);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(1);
            name.setSingleLine(true);
        info.addView(name);
        info.addView(metaLine("📁  " + shortPath(r.path, 26)));
        info.addView(metaLine("💾  " + (r.size > 0 ? fmtSize(r.size) : "未知大小") + " · GBA ROM"));
        info.addView(metaLine("🕒  " + (r.lastEnd > 0 ? "最近 " + fmtWhen(r.lastEnd) + "（累计 " + fmtDur(r.total) + "）" : "还没玩过")));
        info.addView(metaLine("🎮  GBA" + (r.missing ? " · 文件缺失" : "")));
        top.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sheet.addView(top);

        // 按钮行
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(16), 0, dp(6));
        final boolean fav = isFav(r);
        final TextView heart = new TextView(this);
        heart.setText(fav ? "♥  在游戏库中" : "♡  加入游戏库");
        heart.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        heart.setGravity(Gravity.CENTER);
        heart.setPadding(dp(16), dp(12), dp(16), dp(12));
        heart.setTextColor(fav ? C_ACCENT : C_INK);
        heart.setBackground(roundStroke(C_CARD, 24, fav ? C_ACCENT : C_CHIP, 1.5f));
        heart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (isFav(r)) { favKeys.remove(r.key); favorites.remove(displayOf(r)); favorites.remove(baseOf(r)); }
                else { favKeys.add(r.key); favorites.remove(displayOf(r)); favorites.remove(baseOf(r)); }
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putStringSet(KEY_FAV_KEYS, new HashSet<>(favKeys))
                        .putStringSet(KEY_FAV, new HashSet<>(favorites)).apply();
                boolean nf = isFav(r);
                heart.setText(nf ? "♥  在游戏库中" : "♡  加入游戏库");
                heart.setTextColor(nf ? C_ACCENT : C_INK);
                heart.setBackground(roundStroke(C_CARD, 24, nf ? C_ACCENT : C_CHIP, 1.5f));
                applyFilter();
            }
        });
        btns.addView(heart, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView play = new TextView(this);
        play.setText("▶  开始");
        play.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        play.setTextColor(Color.WHITE);
        play.setGravity(Gravity.CENTER);
        play.setPadding(dp(24), dp(12), dp(24), dp(12));
        play.setBackground(accentGradient(24));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = dp(10);
        play.setLayoutParams(plp);
        final android.app.Dialog dlg = new android.app.Dialog(this);
        currentDetail = dlg;
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { dlg.dismiss(); } catch (Throwable ignored) {}
                launch(r);
            }
        });
        btns.addView(play);
        sheet.addView(btns);

        // 标签
        LinearLayout tags = new LinearLayout(this);
        tags.setOrientation(LinearLayout.HORIZONTAL);
        tags.setPadding(0, dp(8), 0, dp(8));
        tags.addView(tagChip("本地 ROM"));
        tags.addView(tagChip("GBA"));
        sheet.addView(tags);

        // 最近的存档（可点读档）
        LinearLayout saveHead = new LinearLayout(this);
        saveHead.setOrientation(LinearLayout.HORIZONTAL);
        saveHead.setGravity(Gravity.CENTER_VERTICAL);
        saveHead.setPadding(0, dp(10), 0, dp(6));
        TextView st = new TextView(this);
        st.setText("最近的存档");
        st.setTextColor(C_INK);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        st.setTypeface(Typeface.DEFAULT_BOLD);
        saveHead.addView(st, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView sc = new TextView(this);
        sc.setText("加载中…");
        sc.setTextColor(C_MUTED);
        sc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        saveHead.addView(sc);
        sheet.addView(saveHead);

        final LinearLayout slotBox = new LinearLayout(this);
        slotBox.setOrientation(LinearLayout.VERTICAL);
        sheet.addView(slotBox);

        bg.execute(new Runnable() {
            @Override public void run() {
                final List<SaveSlot> slots = new ArrayList<>();
                final Map<Integer, Long> times = new HashMap<>();
                try {
                    List<SaveSlot> ss = SaveSlotUtils.loadLocalSaveSlots(baseOf(r));
                    if (ss != null) slots.addAll(ss);
                } catch (Throwable t) {
                    GamelibLog.w(GameLibraryActivity.this, "loadSaveSlots", t);
                }
                for (SaveSlot x : slots) times.put(x.id, metaTime(x));
                Collections.sort(slots, new Comparator<SaveSlot>() {
                    @Override public int compare(SaveSlot x, SaveSlot y) {
                        long tx = times.containsKey(x.id) ? times.get(x.id) : 0L;
                        long ty = times.containsKey(y.id) ? times.get(y.id) : 0L;
                        return Long.compare(ty, tx);
                    }
                });
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // 旋转/销毁/弹窗已关时不再更新旧视图（#3）
                        if (isFinishing() || isDestroyed()) return;
                        if (dlg == null || !dlg.isShowing()) return;
                        sc.setText(slots.size() + " 个条目");
                        populateSlots(slotBox, slots, times, r, dlg);
                    }
                });
            }
        });

        ScrollView sv = new ScrollView(this);
        sv.addView(sheet);
        dlg.setContentView(sv);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.94f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
    }

    private void populateSlots(LinearLayout container, List<SaveSlot> slots,
                               Map<Integer, Long> times, final Row r, final android.app.Dialog dlg) {
        if (isFinishing() || isDestroyed()) return;
        if (dlg != null && !dlg.isShowing()) return;
        container.removeAllViews();
        if (slots == null || slots.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("暂无存档");
            none.setTextColor(C_MUTED);
            none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            none.setGravity(Gravity.CENTER);
            none.setBackground(round(C_TRACK, 16));
            none.setPadding(dp(14), dp(18), dp(14), dp(18));
            container.addView(none);
            return;
        }
        for (final SaveSlot slot : slots) {
            final long mt = times != null && times.containsKey(slot.id) ? times.get(slot.id) : 0L;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(round(C_TRACK, 14));
            row.setPadding(dp(14), dp(11), dp(14), dp(11));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(6);
            row.setLayoutParams(rlp);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView nm = new TextView(this);
            nm.setText(slot.getName());
            nm.setTextColor(C_INK);
            nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            nm.setTypeface(Typeface.DEFAULT_BOLD);
            col.addView(nm);
            TextView tm = new TextView(this);
            tm.setText("最近游玩：" + (mt > 0 ? fmtTime(mt) : "未知"));
            tm.setTextColor(C_MUTED);
            tm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tm.setPadding(0, dp(2), 0, 0);
            col.addView(tm);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView go = new TextView(this);
            go.setText("读取 ▶");
            go.setTextColor(Color.WHITE);
            go.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            go.setBackground(accentGradient(14));
            go.setPadding(dp(12), dp(6), dp(12), dp(6));
            row.addView(go);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { if (dlg != null) dlg.dismiss(); } catch (Throwable ignored) {}
                    launchWithSlot(r, slot.id);
                }
            });
            container.addView(row);
        }
    }

    private static long metaTime(SaveSlot slot) {
        try {
            return SaveSlotUtils.loadMetaTime(slot.file);
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static String fmtTime(long ms) {
        if (ms <= 0) return "未知";
        return new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(ms));
    }

    private static String shortPath(String path, int max) {
        if (path == null) return "";
        if (path.length() <= max) return path;
        return "…" + path.substring(path.length() - max);
    }

    private TextView metaLine(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(C_MUTED);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setPadding(0, dp(4), 0, 0);
        return t;
    }

    private TextView tagChip(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(C_INK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setBackground(round(C_CHIP, 14));
        t.setPadding(dp(12), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    // ---------------- 长按换封面 ----------------

    private void showCoverMenu(final Row r) {
        final String[] items = {"导入自定义封面", "重新联网获取封面", "恢复自动封面（清除自定义）"};
        dialogBuilder()
                .setTitle(displayOf(r))
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        if (which == 0) {
                            pendingCoverRow = r;
                            pendingCoverPath = r.path;
                            pendingCoverBaseName = baseOf(r);
                            try {
                                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                                i.setType("image/*");
                                i.addCategory(Intent.CATEGORY_OPENABLE);
                                startActivityForResult(Intent.createChooser(i, "选择封面图片"), REQ_PICK_COVER);
                            } catch (Throwable t) {
                                Toast.makeText(GameLibraryActivity.this, "无法打开选择器：" + t.getMessage(), Toast.LENGTH_SHORT).show();
                            }
                        } else if (which == 1) {
                            bg.execute(new Runnable() {
                                @Override public void run() {
                                    try {
                                        new File(CoverStore.dir(GameLibraryActivity.this),
                                                Integer.toHexString(baseOf(r).hashCode()) + ".none").delete();
                                        boolean ok = r.path != null
                                                && OnlineCover.tryOnline(GameLibraryActivity.this, new File(r.path),
                                                baseOf(r), CoverStore.boxFile(GameLibraryActivity.this, baseOf(r)), true);
                                        final boolean fok = ok;
                                        runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                if (isFinishing() || isDestroyed()) return;
                                                coverCache.remove(baseOf(r));
                                                notifyCoverRow(r);
                                                Toast.makeText(GameLibraryActivity.this, fok ? "已更新封面" : "没找到在线封面", Toast.LENGTH_SHORT).show();
                                            }
                                        });
                                    } catch (Throwable ignored) {
                                    }
                                }
                            });
                        } else {
                            CoverStore.clearCustom(GameLibraryActivity.this, baseOf(r));
                            coverCache.remove(baseOf(r));
                            notifyCoverRow(r);
                            Toast.makeText(GameLibraryActivity.this, "已恢复自动封面", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_COVER) {
            // 重建后 pendingCoverRow 可能为空，按 onSaveInstanceState 保存的 path 找回（#6）
            if (pendingCoverRow == null) pendingCoverRow = resolvePendingCoverRow();
            if (resultCode == RESULT_OK && data != null && data.getData() != null && pendingCoverRow != null) {
                final Uri uri = data.getData();
                final Row pr = pendingCoverRow;
                bg.execute(new Runnable() {
                    @Override public void run() {
                        final boolean ok = CoverStore.saveCustomFromUri(GameLibraryActivity.this, baseOf(pr), uri);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                coverCache.remove(baseOf(pr));
                                notifyCoverRow(pr);
                                Toast.makeText(GameLibraryActivity.this, ok ? "封面已更新" : "导入失败（图片无法读取）", Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                });
            }
            pendingCoverRow = null;
            pendingCoverPath = null;
            pendingCoverBaseName = null;
        } else if (requestCode == REQ_PICK_ROM) {
            if (resultCode == RESULT_OK && data != null) {
                final java.util.List<Uri> uris = new ArrayList<>();
                if (data.getClipData() != null) {
                    for (int i = 0; i < data.getClipData().getItemCount(); i++)
                        uris.add(data.getClipData().getItemAt(i).getUri());
                } else if (data.getData() != null) uris.add(data.getData());
                if (uris.isEmpty()) {
                    Toast.makeText(this, "没有选中文件", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "正在导入 " + uris.size() + " 个文件…",
                            Toast.LENGTH_SHORT).show();
                    bg.execute(new Runnable() {
                        @Override public void run() {
                            final int[] res = importPickedRoms(uris);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    StringBuilder msg = new StringBuilder();
                                    if (res[0] > 0) msg.append("已导入 ").append(res[0]).append(" 个游戏");
                                    if (res[1] > 0) msg.append(msg.length() > 0 ? "；" : "")
                                            .append(res[1]).append(" 个已存在，跳过未覆盖");
                                    if (res[2] > 0) msg.append(msg.length() > 0 ? "；" : "")
                                            .append(res[2]).append(" 个格式不支持（只收 .gba/.zip/.7z/.rar）");
                                    if (res[3] > 0) msg.append(msg.length() > 0 ? "；" : "")
                                            .append(res[3]).append(" 个读取失败");
                                    if (msg.length() == 0) msg.append("没有导入");
                                    Toast.makeText(GameLibraryActivity.this, msg.toString(),
                                            Toast.LENGTH_LONG).show();
                                    if (res[0] > 0 || res[1] > 0) {
                                        tab = 2; getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt(KEY_TAB, 2).apply(); updateTabStyles(); refreshAsync(true);
                                    }
                                }
                            });
                        }
                    });
                }
            }
            if (resultCode != RESULT_OK) {
                Toast.makeText(this, "已取消导入", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_PICK_SKIN) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                final Uri tree = data.getData();
                final Context ctx = this;
                bg.execute(new Runnable() {
                    @Override public void run() {
                        final String msg = PadSkinPack.importFromZip(ctx, tree);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                Toast.makeText(GameLibraryActivity.this, msg, Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                });
            }
        }
    }

    // ---------------- 数据 ----------------

    /** 按基名出现次数给显示名加后缀；baseName 本身永不修改（#4）。 */
    private static void assignDisplayName(Row r, Map<String, Integer> baseCounts) {
        String base = baseOf(r);
        Integer c = baseCounts.get(base);
        int n = c == null ? 1 : c + 1;
        baseCounts.put(base, n);
        r.displayName = n == 1 ? base : base + " (" + n + ")";
    }

    // 注意：本方法只在 refreshAsync 的 bg 线程调用（scan/buildRows 已后台化，#2 核实成立无需再改）
    private List<Row> buildRows() {
        loadScanLimits();
        List<Row> out = new ArrayList<>();
        // byBase：基名→首个 Row（统计按基名对齐）；唯一键是 path（pathIndex），重名文件各自成行
        Map<String, Row> byBase = new ConcurrentHashMap<>();
        Map<String, Integer> baseCounts = new HashMap<>();
        pathIndex = new ConcurrentHashMap<>();
        archiveInspections = 0;
        scanTruncated = false;

        HashSet<String> seenDirs = new HashSet<>();
        // 网盘导入目录固定纳入扫描，否则下载的游戏不会自动入库
        try {
            File roms = new File(android.os.Environment.getExternalStorageDirectory(), "yoGBA/roms");
            if (roms.isDirectory() && seenDirs.add(roms.getAbsolutePath())) {
                scan(roms, 0, byBase, baseCounts, out);
            }
            File appRoms = getExternalFilesDir("roms");
            if (appRoms != null && appRoms.isDirectory() && seenDirs.add(appRoms.getAbsolutePath())) {
                scan(appRoms, 0, byBase, baseCounts, out);
            }
            File innerRoms = new File(getFilesDir(), "roms");
            if (innerRoms.isDirectory() && seenDirs.add(innerRoms.getAbsolutePath())) {
                scan(innerRoms, 0, byBase, baseCounts, out);
            }
        } catch (Throwable ignored) {
        }
        // 不再扫描手机历史目录：只认手动导入目录 yoGBA/roms，避免非游戏 GBA 文件入库
        final long now = System.currentTimeMillis();
        final long GRACE_MS = 7L * 24 * 3600 * 1000; // 文件缺失宽限期：7 倍 天，避免 SD 未挂载时误删统计
        try {
            JSONObject root = GameLibStats.loadAll(this);
            JSONObject games = root.optJSONObject("games");
            if (games != null) {
                JSONObject cleaned = new JSONObject();
                Iterator<String> it = games.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    JSONObject g = games.optJSONObject(key);
                    if (g == null) continue;
                    String path = g.optString("path", "");
                    File pf = (path != null && path.length() > 0) ? new File(path) : null;
                    boolean pathExists = pf != null && pf.exists();
                    // 先按 path 精确对齐（重名时区分文件），再按基名兜底（旧统计键可能带 " (2)" 后缀）
                    Row target = (pf != null && path.length() > 0) ? pathIndex.get(path) : null;
                    if (target == null) target = byBase.get(key);

                    if (target == null && pathExists) {
                        boolean validGame = isValidGameFile(pf);
                        if (validGame) {
                            String disp = displayNameForGame(pf);
                            target = pathIndex.get(path);
                            if (target == null) {
                                target = new Row();
                                target.baseName = disp;
                                assignDisplayName(target, baseCounts);
                                target.path = path;
                                target.key = GameKeys.of(path, disp);
                                try { target.size = pf.length(); target.importTime = pf.lastModified(); } catch (Throwable ignored) {}
                                byBase.putIfAbsent(disp, target);
                                pathIndex.put(path, target);
                                out.add(target);
                            }
                        } else {
                            continue; // 文件存在但不是游戏（类型不符/损坏）→ 丢弃
                        }
                    }

                    if (target == null) {
                        // 文件不存在：宽限期内保留（标 missing），超期才清
                        long miss = g.optLong("missingSince", 0L);
                        if (miss <= 0) miss = now;
                        if (now - miss > GRACE_MS) continue;
                        target = new Row();
                        target.baseName = key;
                        assignDisplayName(target, baseCounts);
                        target.path = path;
                        target.key = GameKeys.of(path, key);
                        target.missing = true;
                        target.total = g.optLong("total", 0L);
                        target.lastEnd = g.optLong("lastEnd", 0L);
                        target.lastDur = g.optLong("lastDur", 0L);
                        byBase.putIfAbsent(key, target);
                        if (path.length() > 0) pathIndex.put(path, target);
                        out.add(target);
                    } else {
                        long t = g.optLong("total", 0L);
                        long le = g.optLong("lastEnd", 0L);
                        long ld = g.optLong("lastDur", 0L);
                        if (target.total == 0L && target.lastEnd == 0L) {
                            target.total = t; target.lastEnd = le; target.lastDur = ld;
                        } else {
                            target.total = Math.max(target.total, t);
                            target.lastEnd = Math.max(target.lastEnd, le);
                            target.lastDur = Math.max(target.lastDur, ld);
                        }
                    }

                    // 统计键统一写基名（旧的带后缀键在此迁移）；重名共用一条，取最大值合并
                    String statKey = baseOf(target);
                    JSONObject cg = cleaned.optJSONObject(statKey);
                    if (cg == null) { cg = new JSONObject(); cleaned.put(statKey, cg); }
                    cg.put("total", Math.max(cg.optLong("total", 0L), target.total));
                    cg.put("lastEnd", Math.max(cg.optLong("lastEnd", 0L), target.lastEnd));
                    cg.put("lastDur", Math.max(cg.optLong("lastDur", 0L), target.lastDur));
                    if (target.path != null && target.path.length() > 0) cg.put("path", target.path);
                    if (target.missing) cg.put("missingSince", g.optLong("missingSince", now));
                }
                try {
                    root.put("games", cleaned);
                    GameLibStats.persist(this, root);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }

        for (Row r : out) {
            try {
                List<SaveSlot> slots = SaveSlotUtils.loadLocalSaveSlots(baseOf(r));
                r.hasSave = new File(FilePathConfigs.getSaveDirectory(), baseOf(r) + ".sav").exists()
                        || (slots != null && !slots.isEmpty());
            } catch (Throwable ignored) {
            }
            try {
                r.hasCheat = new File(FilePathConfigs.getCheatDirectory(), baseOf(r) + ".cht").exists();
            } catch (Throwable ignored) {
            }
        }

        Collections.sort(out, new Comparator<Row>() {
            @Override public int compare(Row a, Row b) {
                boolean pa = a.lastEnd > 0, pb = b.lastEnd > 0;
                if (pa != pb) return pa ? -1 : 1;
                if (pa && pb) return Long.compare(b.lastEnd, a.lastEnd);
                return displayOf(a).compareToIgnoreCase(displayOf(b));
            }
        });
        return out;
    }

    private static String extOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean isArchiveExt(String ext) {
        for (String e : ARCHIVE_EXTS) if (e.equals(ext)) return true;
        return false;
    }

    private static boolean looksGarbled(String s) {
        if (s == null || s.length() == 0) return true;
        if (s.indexOf('\uFFFD') >= 0) return true; // 替换字符
        int run = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isISOControl(ch)) return true;
            if (ch >= 0x80 && ch <= 0x9F) return true; // C1 控制区（mojibake 常见）
            if (ch >= 0xC0 && ch <= 0xFF) {
                run++;
                if (run >= 3) return true; // 连续 ≥3 个拉丁扩展字符才是典型乱码
            } else {
                run = 0;
            }
        }
        return s.contains("\u00C3\u00A2") || s.contains("\u00E2\u20AC") || s.contains("\u00EF\u00BF\u00BD");
    }

    private static boolean ignoredArchivePath(String p) {
        if (p == null || p.isEmpty()) return true;
        for (String seg : p.replace('\\', '/').split("/")) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.startsWith(".") || seg.equals("__MACOSX")) return true;
        }
        String base = p.substring(p.lastIndexOf('/') + 1);
        return base.startsWith("._");
    }

    private static boolean shouldSkipDir(String name) {
        return name.startsWith(".") || name.equalsIgnoreCase("Android")
                || name.equalsIgnoreCase("yoGBA") || name.equalsIgnoreCase("DSH-Go");
    }

    private String archiveInnerGbaName(File f) {
        String key = f.getAbsolutePath();
        String hit = archiveGbaCache.get(key);
        if (hit != null) return hit.length() == 0 ? null : hit;
        // 容量由 LRU removeEldestEntry(>800) 控制，不再整表 clear()
        if (scanMaxArchives > 0 && archiveInspections >= scanMaxArchives) return null;
        archiveInspections++;
        RandomAccessFile raf = null;
        IInArchive arch = null;
        ISimpleInArchive simple = null;
        try {
            raf = new RandomAccessFile(f, "r");
            IInStream in = new RandomAccessFileInStream(raf);
            arch = SevenZip.openInArchive(null, in);
            simple = arch.getSimpleInterface();
            ISimpleInArchiveItem[] items = simple.getArchiveItems();
            if (items != null) {
                for (ISimpleInArchiveItem it : items) {
                    if (it == null || it.isFolder()) continue;
                    String p = it.getPath();
                    if (ignoredArchivePath(p)) continue;
                    if ("gba".equals(extOf(p))) { archiveGbaCache.put(key, p); return p; }
                }
            }
            archiveGbaCache.put(key, "");
            return null;
        } catch (Throwable t) {
            archiveGbaCache.put(key, "");
            return null;
        } finally {
            try { if (simple != null) simple.close(); } catch (Throwable ignored) {}
            try { if (arch != null) arch.close(); } catch (Throwable ignored) {}
            try { if (raf != null) raf.close(); } catch (Throwable ignored) {}
        }
    }

    private String displayNameForGame(File f) {
        if (f == null) return "";
        String ext = extOf(f.getName());
        String archiveBase = new FileNameBean(f.getName()).getName();
        if (isArchiveExt(ext)) {
            String inner = archiveInnerGbaName(f);
            if (inner != null && inner.length() > 0) {
                String n = new FileNameBean(inner).getName();
                if (n != null && n.length() > 0 && !looksGarbled(n)) return n;
            }
            return archiveBase;
        }
        String n = new FileNameBean(f.getName()).getName();
        return (n == null || n.length() == 0) ? f.getName() : n;
    }

    private boolean isValidGameFile(File f) {
        if (f == null || !f.isFile()) return false;
        String ext = extOf(f.getName());
        if ("gba".equals(ext)) return f.length() > 0xC0;
        if (isArchiveExt(ext)) return archiveInnerGbaName(f) != null;
        return false;
    }

    private void scan(File dir, int depth, Map<String, Row> byBase, Map<String, Integer> baseCounts, List<Row> out) {
        if ((scanMaxDepth > 0 && depth > scanMaxDepth) || (scanMaxArchives > 0 && archiveInspections >= scanMaxArchives)) return;
        if (scanMaxFiles > 0 && out.size() >= scanMaxFiles) { scanTruncated = true; return; }
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (scanMaxFiles > 0 && out.size() >= scanMaxFiles) { scanTruncated = true; return; }
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (!shouldSkipDir(n)) scan(f, depth + 1, byBase, baseCounts, out);
                continue;
            }
            String ext = extOf(n);
            String display = null;
            if ("gba".equals(ext)) {
                if (f.length() > 0xC0) display = new FileNameBean(n).getName();
            } else if (isArchiveExt(ext)) {
                String inner = archiveInnerGbaName(f);
                if (inner != null) {
                    String cand = new FileNameBean(inner).getName();
                    if (cand != null && cand.length() > 0 && !looksGarbled(cand)) display = cand;
                    else display = new FileNameBean(n).getName();
                }
            }
            if (display == null || display.length() == 0) continue;
            String absPath = f.getAbsolutePath();
            if (pathIndex.containsKey(absPath)) continue; // 同一文件被重叠目录重复扫到，只留一行
            Row r = new Row();
            r.baseName = display;                 // 基名永不加后缀，存档/统计/金手指靠它对齐
            assignDisplayName(r, baseCounts);     // 重名只影响显示名 " (2)"
            r.path = absPath;
            r.key = GameKeys.of(r.path, r.baseName);
            try { r.size = f.length(); r.importTime = f.lastModified(); } catch (Throwable ignored) {}
            byBase.putIfAbsent(r.baseName, r);
            pathIndex.put(r.path, r);
            out.add(r);
        }
    }

    private void fetchOnlineCoversAsync(final List<Row> rows) {
        if (!onlineCover) return;
        final List<Row> snapshot = new ArrayList<>(rows);
        // 文件存在性检查放到后台，避免 UI 线程 3×N 次 File.exists()
        bg.execute(new Runnable() {
            @Override public void run() {
                int submitted = 0;
                for (final Row r : snapshot) {
                    if (submitted >= 80) break;
                    if (r == null || r.path == null || r.path.length() == 0) continue;
                    if (CoverStore.boxFile(GameLibraryActivity.this, baseOf(r)).exists()) continue;
                    if (CoverStore.customFile(GameLibraryActivity.this, baseOf(r)).exists()) continue;
                    if (OnlineCover.recentlyFailed(GameLibraryActivity.this, baseOf(r))) continue;
                    if (!new File(r.path).exists()) continue;
                    submitted++;
                    netPool.submit(new Runnable() {
                        @Override public void run() {
                            boolean ok = OnlineCover.tryOnline(GameLibraryActivity.this, new File(r.path),
                                    baseOf(r), CoverStore.boxFile(GameLibraryActivity.this, baseOf(r)));
                            if (ok) {
                                coverCache.remove(baseOf(r));
                                notifyCoversChanged(baseOf(r));
                            }
                        }
                    });
                }
            }
        });
    }

    /** 封面批量刷新：500ms 合并后只 notifyItemChanged 命中的位置，不再全表 rebind（#7）。 */
    private final Runnable coverNotifyRunnable = new Runnable() {
        @Override public void run() {
            coverNotifyScheduled = false;
            List<String> bases;
            synchronized (coverDirtyBases) {
                bases = new ArrayList<>(coverDirtyBases);
                coverDirtyBases.clear();
            }
            if (adapter == null) return;
            for (String base : bases) {
                List<Integer> ps = shownPosByBase.get(base);
                if (ps == null) continue;
                for (int pos : ps) {
                    if (pos >= 0 && pos < shownRows.size()) adapter.notifyItemChanged(pos);
                }
            }
        }
    };

    private void notifyCoversChanged(String baseName) {
        if (baseName != null) {
            synchronized (coverDirtyBases) { coverDirtyBases.add(baseName); }
        }
        if (coverNotifyScheduled || content == null) return;
        coverNotifyScheduled = true;
        content.postDelayed(coverNotifyRunnable, 500);
    }

    /** 单个游戏封面变化时立即局部刷新（换封面/导入/恢复自动）。 */
    private void notifyCoverRow(Row r) {
        if (adapter == null || r == null) return;
        List<Integer> ps = shownPosByBase.get(baseOf(r));
        if (ps == null) return;
        for (int pos : ps) {
            if (pos >= 0 && pos < shownRows.size()) adapter.notifyItemChanged(pos);
        }
    }

    private void launchWithSlot(Row r, int slotId) {
        launchInternal(r, slotId);
    }

    private void launch(Row r) {
        launchInternal(r, -1);
    }

    /**
     * 启动游戏（#1）：processFile（压缩包解压/读 ROM）放后台线程，主线程只弹进度+startActivity；
     * launching 守卫防连点重复启动。gamelibName 传基名，统计/封面/读档靠它对齐（#4）。
     */
    private void launchInternal(final Row r, final int slotId) {
        if (r == null || launching) return;
        if (r.path == null || r.path.length() == 0) {
            Toast.makeText(this, "文件不存在：" + displayOf(r), Toast.LENGTH_SHORT).show();
            return;
        }
        launching = true;
        try {
            launchDialog = dialogBuilder()
                    .setMessage("正在打开「" + displayOf(r) + "」…")
                    .setView(new ProgressBar(this))
                    .setCancelable(false)
                    .show();
        } catch (Throwable ignored) {
            launchDialog = null;
        }
        launchExec.execute(new Runnable() {
            @Override public void run() {
                RomFileResult res = null;
                Throwable err = null;
                boolean exists = false;
                try {
                    exists = new File(r.path).exists();
                    if (exists) res = RomUtils.processFile(new XFile(new File(r.path)));
                } catch (Throwable t) {
                    err = t;
                }
                final RomFileResult fres = res;
                final Throwable ferr = err;
                final boolean fexists = exists;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        launching = false;
                        try {
                            if (launchDialog != null && launchDialog.isShowing()) launchDialog.dismiss();
                        } catch (Throwable ignored) {
                        }
                        launchDialog = null;
                        if (isFinishing() || isDestroyed()) return;
                        if (!fexists) {
                            Toast.makeText(GameLibraryActivity.this,
                                    "文件不存在：" + displayOf(r), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (ferr != null) {
                            Toast.makeText(GameLibraryActivity.this,
                                    "打开失败：" + ferr.getMessage(), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (fres == null) {
                            Toast.makeText(GameLibraryActivity.this,
                                    "无法打开：" + displayOf(r), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            Intent i = new Intent(GameLibraryActivity.this, EmulatorActivity.class);
                            i.putExtra("romFileResult", fres);
                            i.putExtra("gamelibName", baseOf(r));
                            i.putExtra("gamelibPath", r.path);
                            if (slotId >= 0) i.putExtra("gamelibStateSlot", slotId);
                            startActivity(i);
                        } catch (Throwable t) {
                            Toast.makeText(GameLibraryActivity.this,
                                    "打开失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        });
    }

    // ---------------- 时间/大小 ----------------

    private static String fmtDur(long ms) {
        long min = ms / 60000L;
        if (min < 1) return "不到1分";
        long h = min / 60, m = min % 60;
        if (h > 0) return m > 0 ? h + "小时" + m + "分" : h + "小时";
        return m + "分";
    }

    private static String fmtSize(long bytes) {
        if (bytes <= 0) return "";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.CHINA, "%.0fKB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.CHINA, "%.1fMB", mb);
        return String.format(Locale.CHINA, "%.2fGB", mb / 1024.0);
    }

    private static String fmtWhen(long ts) {
        if (ts <= 0) return "还没玩过";
        long day = 24L * 3600L * 1000L;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        long todayStart = cal.getTimeInMillis(); // 本地零点
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.CHINA);
        if (ts >= todayStart - day) {
            String t = hm.format(new Date(ts));
            return (ts < todayStart ? "昨天 " : "今天 ") + t;
        }
        return new SimpleDateFormat("M月d日", Locale.CHINA).format(new Date(ts));
    }

    // ---------------- 适配器 ----------------

    private void bindCover(final ImageView iv, final String name, final int maxW) {
        bindCover(iv, null, name, maxW);
    }

    private void bindCover(final ImageView iv, final TextView initial, final String name, final int maxW) {
        Bitmap b = coverCache.get(name);
        if (b != null && !b.isRecycled()) {
            iv.setImageBitmap(b);
            iv.setTag(name);
            if (initial != null) initial.setVisibility(View.GONE);
            return;
        }
        iv.setImageDrawable(null);
        if (initial != null) initial.setVisibility(View.VISIBLE);
        iv.setTag(name);
        coverPool.submit(new Runnable() {
            @Override public void run() {
                final Bitmap bb = CoverStore.load(GameLibraryActivity.this, name, maxW);
                if (bb != null) {
                    coverCache.put(name, bb);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (name.equals(iv.getTag())) {
                                iv.setImageBitmap(bb);
                                if (initial != null) initial.setVisibility(View.GONE);
                            }
                        }
                    });
                }
            }
        });
    }

    private static final int VT_LIST = 0;
    private static final int VT_GRID = 1;

    private final class VH extends RecyclerView.ViewHolder {
        ImageView iv;
        TextView name;
        TextView info;
        TextView badgeBadge;
        TextView initial;
        FrameLayout card;
        VH(View v) { super(v); }
    }

    /** 副标题随排序语义显示时间；大图标双时间。 */
    private String subtitleOf(Row r, boolean both) {
        String played = r.lastEnd > 0 ? fmtWhen(r.lastEnd) + "玩过" : "从未玩过";
        String imported = r.importTime > 0 ? "导入 " + fmtWhen(r.importTime) : "";
        if (both) {
            String size = r.size > 0 ? fmtSize(r.size) : "";
            return size.length() > 0 ? played + " · " + size : played;
        }
        int eff = tab == 1 ? 0 : tab == 2 ? 1 : sortMode;
        if (eff == 1) return imported.length() > 0 ? imported : played;
        if (eff == 2 || eff == 3) return r.size > 0 ? fmtSize(r.size) : played;
        return played + (r.size > 0 ? " · " + fmtSize(r.size) : "");
    }

    private final class LibAdapter extends RecyclerView.Adapter<VH> {
        private final int mode; // 0列表 1小图标 2大图标
        private final boolean grid;

        LibAdapter(int mode) { this.mode = mode; this.grid = mode > 0; }

        @Override public int getItemViewType(int p) { return grid ? VT_GRID : VT_LIST; }
        @Override public int getItemCount() { return shownRows.size(); }

        @Override public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            return viewType == VT_GRID ? buildGridHolder() : buildListHolder();
        }

        @Override public void onViewRecycled(VH h) {
            // 清 tag 让在途封面任务回调失效，避免串图/持有旧 Bitmap（#5）
            if (h.iv != null) {
                h.iv.setTag(null);
                h.iv.setImageDrawable(null);
            }
            super.onViewRecycled(h);
        }

        @Override public void onBindViewHolder(VH h, int position) {
            if (position < 0 || position >= shownRows.size()) return;
            Row r = shownRows.get(position);
            if (h.initial != null) {
                String nm = displayOf(r).trim();
                h.initial.setText(initialOf(nm));
            }
            if (h.badgeBadge != null) h.badgeBadge.setVisibility(isFav(r) ? View.VISIBLE : View.GONE);
            bindCover(h.iv, h.initial, baseOf(r), grid ? 360 : 160);
            h.itemView.setContentDescription(displayOf(r) + "，" + (r.lastEnd > 0 ? "最近 " + fmtWhen(r.lastEnd) : "还没玩过"));
            h.name.setText(displayOf(r));
            h.info.setText(subtitleOf(r, mode == 2));
        }

        private VH buildGridHolder() {
            LinearLayout card = new LinearLayout(GameLibraryActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            // 列数由 installContent/spansForMode 统一决定，此处不再自算
            RecyclerView.LayoutParams rlp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(dp(4), dp(4), dp(4), dp(10));
            card.setLayoutParams(rlp);

            FrameLayout coverBox = new FrameLayout(GameLibraryActivity.this);
            coverBox.setBackground(roundStroke(C_CARD, R_CARD, shade(C_CHIP, 1.3f), 1f));
            coverBox.setClipToOutline(true);
            coverBox.setElevation(dp(2));
            ImageView iv = new ImageView(GameLibraryActivity.this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackground(placeholderGradient());
            coverBox.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView initial = placeholderInitial(34);
            coverBox.addView(initial, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView favBadge = new TextView(GameLibraryActivity.this);
            favBadge.setText("♥");
            favBadge.setTextColor(0xFFFFC65C);
            favBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            favBadge.setGravity(Gravity.CENTER);
            favBadge.setBackground(round(Color.argb(140, 20, 20, 43), 12));
            favBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
            favBadge.setVisibility(View.GONE);
            FrameLayout.LayoutParams fblp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fblp.gravity = Gravity.TOP | Gravity.END;
            fblp.setMargins(0, dp(7), dp(7), 0);
            coverBox.addView(favBadge, fblp);
            card.addView(coverBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(mode == 2 ? DP_GRID_COVER_L : DP_GRID_COVER_S)));

            TextView name = new TextView(GameLibraryActivity.this);
            name.setTextColor(C_INK);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setSingleLine(true); // 长标题单行省略，格高一致不撑行
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(dp(2), dp(7), dp(2), 0);
            card.addView(name);

            TextView info = new TextView(GameLibraryActivity.this);
            info.setTextColor(C_MUTED);
            info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            info.setSingleLine(true);
            info.setEllipsize(TextUtils.TruncateAt.END);
            info.setPadding(dp(2), dp(2), dp(2), 0);
            card.addView(info);

            VH h = new VH(card);
            h.iv = iv;
            h.initial = initial;
            h.badgeBadge = favBadge;
            h.name = name;
            h.info = info;
            return h;
        }

        private VH buildListHolder() {
            LinearLayout row = new LinearLayout(GameLibraryActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(roundStroke(C_CARD, R_CARD, shade(C_CHIP, isDarkTheme() ? 1.35f : 0.92f), 1f));
            row.setPadding(dp(8), dp(8), dp(12), dp(8));
            RecyclerView.LayoutParams rlp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(DP_LIST_ROW));
            rlp.setMargins(dp(4), dp(4), dp(4), dp(8));
            row.setLayoutParams(rlp);
            row.setElevation(dp(2));

            FrameLayout coverBox = new FrameLayout(GameLibraryActivity.this);
            coverBox.setBackground(placeholderGradient());
            coverBox.setClipToOutline(true);
            ImageView iv = new ImageView(GameLibraryActivity.this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            coverBox.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView initial = placeholderInitial(20);
            coverBox.addView(initial, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(DP_LIST_COVER), dp(DP_LIST_COVER));
            ilp.rightMargin = dp(10);
            row.addView(coverBox, ilp);

            LinearLayout col = new LinearLayout(GameLibraryActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(GameLibraryActivity.this);
            name.setTextColor(C_INK);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(name);
            TextView info = new TextView(GameLibraryActivity.this);
            info.setTextColor(C_MUTED);
            info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            info.setSingleLine(true);
            info.setEllipsize(TextUtils.TruncateAt.END);
            info.setPadding(0, dp(3), 0, 0);
            col.addView(info);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            VH h = new VH(row);
            h.iv = iv;
            h.initial = initial;
            h.name = name;
            h.info = info;
            h.card = null;
            return h;
        }

        private GradientDrawable placeholderGradient() {
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    isDarkTheme() ? new int[]{0xFF2C2C57, 0xFF4A3A7A, 0xFF8A4A6B}
                            : new int[]{C_CHIP, shade(C_CHIP, 0.88f)});
            g.setCornerRadius(dp(R_CARD));
            return g;
        }
    }

    /** 代码绘制的星空背景 / 空状态插画（星月、山峦、掌机），不引入外部素材。 */
    private final class StarfieldView extends View {
        private final boolean art;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        StarfieldView(Context ctx, boolean art) {
            super(ctx);
            this.art = art;
        }

        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            java.util.Random rnd = new java.util.Random(20261221L);
            int starColor = isDarkTheme() ? 0xFFF2F0FF : C_MUTED;
            int count = art ? 70 : 110;
            for (int i = 0; i < count; i++) {
                float x = rnd.nextFloat() * w;
                float y = rnd.nextFloat() * (art ? h * 0.75f : h);
                float r = 0.8f + rnd.nextFloat() * (art ? 1.8f : 1.4f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(starColor);
                paint.setAlpha(40 + rnd.nextInt(art ? 190 : 110));
                cv.drawCircle(x, y, r, paint);
                if (rnd.nextInt(9) == 0) { // 四角星芒
                    float L = r * 5f;
                    paint.setAlpha(120);
                    paint.setStrokeWidth(1.2f);
                    paint.setStyle(Paint.Style.STROKE);
                    cv.drawLine(x - L, y, x + L, y, paint);
                    cv.drawLine(x, y - L, x, y + L, paint);
                }
            }
            paint.setAlpha(255);
            if (!art) {
                drawMoon(cv, w - dp(34), dp(158), dp(13));
                return;
            }
            // ---- 空状态插画 ----
            drawMoon(cv, w * 0.76f, h * 0.24f, dp(26));
            // 山峦
            Path m1 = new Path();
            m1.moveTo(0, h);
            m1.lineTo(w * 0.22f, h * 0.62f);
            m1.lineTo(w * 0.45f, h * 0.82f);
            m1.lineTo(w * 0.68f, h * 0.58f);
            m1.lineTo(w, h * 0.86f);
            m1.lineTo(w, h);
            m1.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isDarkTheme() ? 0xFF23234A : shade(C_CHIP, 0.94f));
            cv.drawPath(m1, paint);
            Path m2 = new Path();
            m2.moveTo(0, h);
            m2.lineTo(w * 0.34f, h * 0.78f);
            m2.lineTo(w * 0.58f, h * 0.92f);
            m2.lineTo(w * 0.82f, h * 0.74f);
            m2.lineTo(w, h * 0.9f);
            m2.lineTo(w, h);
            m2.close();
            paint.setColor(isDarkTheme() ? 0xFF1B1B3A : shade(C_CHIP, 0.88f));
            cv.drawPath(m2, paint);
            drawHandheld(cv, w / 2f, h * 0.52f, dp(150), dp(86));
        }

        private void drawMoon(Canvas cv, float cx, float cy, float r) {
            int layer = cv.saveLayer(cx - r - 4, cy - r - 4, cx + r + 4, cy + r + 4, null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFC65C);
            paint.setAlpha(isDarkTheme() ? 235 : 200);
            cv.drawCircle(cx, cy, r, paint);
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            cv.drawCircle(cx + r * 0.45f, cy - r * 0.28f, r * 0.85f, paint);
            paint.setXfermode(null);
            paint.setAlpha(255);
            cv.restoreToCount(layer);
        }

        private void drawHandheld(Canvas cv, float cx, float cy, float bw, float bh) {
            float l = cx - bw / 2f, t = cy - bh / 2f;
            RectF body = new RectF(l, t, l + bw, t + bh);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isDarkTheme() ? 0xFF3A3A75 : 0xFFC9C4E8);
            cv.drawRoundRect(body, dp(16), dp(16), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.5f));
            paint.setColor(isDarkTheme() ? 0xFF5A5AA8 : 0xFF9A97C7);
            cv.drawRoundRect(body, dp(16), dp(16), paint);
            // 屏幕
            RectF scr = new RectF(cx - bw * 0.20f, t + bh * 0.14f, cx + bw * 0.18f, t + bh * 0.72f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF14142B);
            cv.drawRoundRect(scr, dp(6), dp(6), paint);
            paint.setColor(0xFFF2F0FF);
            java.util.Random rnd = new java.util.Random(7L);
            for (int i = 0; i < 16; i++) {
                paint.setAlpha(90 + rnd.nextInt(160));
                cv.drawCircle(scr.left + rnd.nextFloat() * scr.width(),
                        scr.top + rnd.nextFloat() * scr.height(), 1.4f, paint);
            }
            paint.setAlpha(255);
            drawMoon(cv, scr.right - dp(13), scr.top + dp(13), dp(7));
            // 十字键
            float dx = l + bw * 0.16f, dy = cy + bh * 0.05f, arm = dp(7), thick = dp(5);
            paint.setColor(isDarkTheme() ? 0xFF23234A : 0xFF6B6F8A);
            cv.drawRoundRect(new RectF(dx - thick / 2f, dy - arm, dx + thick / 2f, dy + arm), 2, 2, paint);
            cv.drawRoundRect(new RectF(dx - arm, dy - thick / 2f, dx + arm, dy + thick / 2f), 2, 2, paint);
            // A/B 键
            paint.setColor(0xFFFF7A59);
            cv.drawCircle(l + bw * 0.86f, cy - bh * 0.08f, dp(9), paint);
            paint.setColor(0xFFFFC65C);
            cv.drawCircle(l + bw * 0.76f, cy + bh * 0.16f, dp(9), paint);
            // 扬声器点
            paint.setColor(isDarkTheme() ? 0xFF5A5AA8 : 0xFF9A97C7);
            for (int i = 0; i < 3; i++) {
                cv.drawCircle(cx - dp(10) + i * dp(10), t + bh * 0.88f, dp(1.8f), paint);
            }
        }
    }
}
