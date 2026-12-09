package com.seekstars.muselauncher;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.Base64;
import android.util.Log;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebHistoryItem;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.ScriptHandler;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.norman.webviewup.lib.UpgradeCallback;
import com.norman.webviewup.lib.WebViewUpgrade;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity {

    private static final String START_URL = "https://muse.ai/";
    private static final int REQ_FILE = 10001;
    private static final int REQ_CONFIG = 10002;
    private static final int REQ_WEB_PERMISSION = 10003;
    private static final long MIN_SPLASH_MS = 500;
    private static final long SPLASH_TIMEOUT_MS = 8000;
    private static final long POPUP_BRIDGE_TIMEOUT_MS = 15000;
    /** muse.ai 登录会话 cookie（httpOnly）。匿名访问只会落下 hatch_native_auth_* 等流程 cookie。 */
    private static final String AUTH_COOKIE_MARKER = "hatch_sess=";

    static {
        if (BuildConfig.DIAG) {
            // 诊断构建专属：把下载命名链路的定案/落盘核对转写进 DiagLog（标签 Download）。
            // 钩子参数在 MediaDownloadHelper 侧已截断、不含签名参数值，此处只拼行。
            MediaDownloadHelper.setDiagListener(new MediaDownloadHelper.DiagListener() {
                @Override
                public void onDestinationResolved(String fileName, String mimeType,
                                                  String nameSource, String rawName) {
                    DiagLog.log("Download", "定案: 名=" + fileName
                            + " | mime=" + mimeType
                            + " | 来源=" + nameSource
                            + " | rawName=" + rawName);
                }

                @Override
                public void onSaved(String requestedName, String actualName, boolean viaSaf) {
                    boolean same = requestedName != null && requestedName.equals(actualName);
                    DiagLog.log("Download", "落盘核对[" + (viaSaf ? "SAF" : "MediaStore")
                            + "]: 请求名=" + requestedName
                            + " | 实际名=" + actualName
                            + (same ? " | 一致" : " | 不一致(存储层改名)"));
                }
            });
        }
    }

    private AccountsStore store;
    /** 网络变化时重新解析当前账号的生效代理（家里/外面自动切换） */
    private ConnectivityManager.NetworkCallback networkCallback;
    private ProfileStore profileStore;
    private boolean darkTheme = true;

    private View rootFrame;
    private DrawerLayout drawerLayout;
    private View drawerContent;
    private View rail;
    private View edgeSwipe;
    private View mainContentArea;
    private ImageButton btnRailExpand;
    private ImageButton btnThemeToggle;
    private ImageButton btnFullscreen;
    private ImageButton btnRailAdd;
    private ImageButton btnDrawerThemeToggle;
    private ImageButton btnCollapse;
    private LinearLayout railAvatars;
    private LinearLayout accountList;
    private View searchBox;
    private ImageView searchIcon;
    private EditText searchInput;
    private TextView drawerTitle;
    private View drawerEmpty;
    private TextView accCount;
    private View btnAddAccount;
    private ImageView addPlusIcon;
    private TextView addAccountTitle;
    private TextView addAccountSub;
    private ImageView shieldIcon;
    private TextView drawerFootnote;
    private FrameLayout webContainer;
    private View emptyState;
    private TextView emptyTile;
    private TextView emptyTitle;
    private TextView emptySub;
    private View splash;
    private TextView splashTile;
    private TextView splashName;
    private TextView splashSub;
    private View errorOverlay;
    private TextView errorTile;
    private TextView errorTitle;
    private TextView errorMsg;
    private TextView errorHint;
    private View btnBackToMuse;
    private ImageView iconBackToMuse;
    private TextView textBackToMuse;
    private ProgressBar webLoadProgress;
    private FrameLayout fullscreenVideoContainer;
    private View customFullscreenView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private Dialog activeContextDialog;
    private View downloadBanner;
    private FrameLayout downloadBadge;
    private ImageView downloadBadgeIcon;
    private TextView textDownloadTitle;
    private TextView textDownloadSaved;
    private ProgressBar downloadProgressBar;
    private TextView btnOpenDownload;
    private View btnGlobalSettings;
    private ImageView globalSettingsIcon;
    private TextView globalSettingsTitle;
    private TextView globalSettingsBadge;
    private int autoApproveLevel;
    private Dialog globalSettingsDialog;
    /** 全局设置弹窗里的同步状态行（同步结束时回写，弹窗关掉后置空） */
    private TextView syncStatusView;
    /** 全局设置弹窗里的「更新专用代理」输入框（弹窗存活期间持有，关闭时落盘后置空） */
    private EditText updateProxyField;
    /** 全局代理检测：弹窗里的控件引用（弹窗重开时换新，关掉后回调写旧控件也无副作用） */
    private TextView proxyCheckSubView;
    private TextView proxyCheckBtnView;
    private TextView proxyCheckSummaryView;
    private LinearLayout proxyCheckResultsView;
    private final AtomicBoolean proxyCheckRunning = new AtomicBoolean(false);
    /** 上次全局代理检测的结果（只存内存，弹窗重开时按此重绘） */
    private List<ProxyCheckRow> lastProxyCheckRows;
    private long lastProxyCheckAt;

    /** 全局代理检测的单账号结果行 */
    private static final class ProxyCheckRow {
        final String name;
        final ProxyChecker.Result home;
        final ProxyChecker.Result outside;
        /** ProxyResolver.SOURCE_*：当前按模式与检测结果会用哪个地址 */
        final String effectiveSource;

        ProxyCheckRow(String name, ProxyChecker.Result home, ProxyChecker.Result outside,
                      String effectiveSource) {
            this.name = name;
            this.home = home;
            this.outside = outside;
            this.effectiveSource = effectiveSource;
        }
    }
    private View updateBadgeDot;
    private TextView updateVersionSub;
    private final TaskBoardStore taskBoard = new TaskBoardStore();
    /** v1.5.20 旁聊原生悬浮状态卡：原装卡采集存储 + 悬浮卡 View + 按旁聊分存的活动缓存（debug21） */
    private CharmHarvestStore charmStore;
    private ThreadStatusCardView threadStatusCardView;
    private final ThreadActivityCache threadActivityCache = new ThreadActivityCache();
    /**
     * debug29 面板模式（宽布局按需触发）：点悬浮卡才临时切宽布局开
     * 状态屏、面板关掉自动恢复。panelModeWebView 非空即处于面板模式
     * （只针对进入时的那个 WebView/旁聊）；panelFactor 是进入时算的
     * 布局放大倍数（取景放大的钳制下限要用）；panelSeenOpen 记录本
     * 次面板模式里探针是否报过面板打开（没报过开就报关不算退出信
     * 号，防刚进入时探针的 closed 把模式误退）；panelFrameCount 与
     * lastPanelFrame/lastPanelTab 各字段记录取景自校正状态（debug32：
     * 同一会话最多取景 FRAME_MAX_COUNT 次，rect/tab 变化超阈值才
     * 重取，防抖动）；panelModeSession 每次进/出递增，作废挂起的
     * 返回键兜底延时任务。
     */
    private WebView panelModeWebView;
    private long panelModeAccountId = -1;
    private String panelModeThreadId;
    private double panelFactor = 1.0;
    private boolean panelSeenOpen;
    private int panelFrameCount;
    private int lastPanelFrameL;
    private int lastPanelFrameT;
    private int lastPanelFrameW;
    private int lastPanelFrameH;
    private int lastPanelTabs;
    private int lastPanelTabL;
    private int lastPanelTabT;
    private int lastPanelTabW;
    private int lastPanelTabH;
    private int panelModeSession;
    /** blob 字节回传组装器 + 每（账号|状态|blobRef 组）最近一次请求时刻（debug20 冷却键含 ref，60 秒防重复触发） */
    private final CharmBlobAssembler charmBlobAssembler = new CharmBlobAssembler();
    private final Map<String, Long> charmBlobRequestedAt = new HashMap<>();
    private boolean taskBoardEnabled;
    private boolean completionSoundEnabled;
    /** 完成铃声去重：同一账号同一对话的 completed 事件 15 秒内只响一次 */
    private final java.util.Map<String, Long> lastCompletionSoundAt = new java.util.HashMap<>();
    /** 探针口径的任务活跃账号（started 置位 / completed 清除），供后台页保活判定 */
    private final java.util.Set<Long> probeActiveAccounts = new java.util.HashSet<>();
    /** 自定义背景层：位于 webContainer 最底层（背景图 + 主题色遮罩），在所有 WebView 之下 */
    private ImageView backgroundImageView;
    private View backgroundScrimView;
    private boolean showingTaskTab;
    private boolean taskListDirty = true;
    private View railTaskWrap;
    private ImageButton btnRailTasks;
    private TextView railTaskBadge;
    private View drawerTabBar;
    private TextView tabAccounts;
    private TextView tabTasks;
    private View accountListWrap;
    private View taskBoardPanel;
    private TextView taskBoardSummary;
    private TextView btnClearAllTasks;
    private TextView taskBoardEmpty;
    private LinearLayout taskList;
    private View downloadDirCard;
    private TextView downloadDirTitle;
    private TextView downloadDirPath;
    private TextView btnPickDownloadDir;
    private TextView btnResetDownloadDir;
    private View updateCard;
    private TextView updateCardTitle;
    private TextView btnCheckUpdate;
    private ActivityResultLauncher<Uri> pickDownloadDirLauncher;
    private ActivityResultLauncher<Intent> installPermissionLauncher;

    private static final String UPDATE_DOWNLOAD_TOKEN = "__app_update__";
    /** 闲置 30 秒自动回收下载工作线程，不下载时零后台线程常驻 */
    private final ExecutorService downloadExecutor = new ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    private final Map<String, WebDownloadSession> activeWebDownloads = new ConcurrentHashMap<>();
    /**
     * 页面回传的 blob 下载指定名（blob url → download 属性值）：注入脚本在链接被点时
     * 经 MuseDownload.noteSuggestedName 写入，DownloadListener 路径按 url 查。
     * 有界访问序 LRU（最多 32 条），桥回调在 WebView 内部线程触发，故同步包装。
     */
    private final Map<String, String> blobSuggestedNames = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 32;
                }
            });
    /** 诊断版浮动探针按钮（仅 BuildConfig.DIAG 时创建，正式版恒为 null） */
    private TextView diagScrollProbeButton;
    private TextView diagStatusCardButton;
    private TextView diagDesktopModeButton;
    private TextView diagWideViewportButton;
    private TextView diagEnvSpoofButton;
    private TextView diagFullSpoofButton;
    private TextView diagTopDigButton;
    /**
     * 桌面模式探针（仅 DIAG）的运行时状态：开启期间被改设置的那个 WebView 与它
     * 的原设置快照（UA / 宽视口 / 概览模式）。全部只存内存、不持久化，App 重启
     * 后 WebView 按 applyMuseWebSettings 的默认口径重建，探针状态自然清零。
     */
    private WebView desktopProbeWebView;
    private String desktopProbeSavedUa;
    private boolean desktopProbeSavedWideViewPort;
    private boolean desktopProbeSavedOverviewMode;
    private boolean desktopProbeOn;
    /** 已开启且正等目标 WebView 的 onPageFinished 触发自动扫描 */
    private boolean desktopProbeScanArmed;
    /**
     * 宽视口探针（仅 DIAG）的运行时状态：被武装的那个 WebView。视口改写只存在
     * 于页面文档内（meta 改写），没有宿主侧设置要快照恢复——关闭时解除武装并
     * 重载，页面即回到自带 viewport。与桌面模式探针互斥（开一个先关另一个）。
     * 同样只存内存、不持久化，App 重启清零。
     */
    private WebView wideViewportProbeWebView;
    private boolean wideViewportProbeOn;
    /** 已开启且正等目标 WebView 的 onPageFinished 触发自动扫描 */
    private boolean wideViewportProbeScanArmed;
    /**
     * 环境伪装探针（仅 DIAG）的运行时状态：被武装的那个 WebView、document-start
     * 脚本的注册句柄（关闭时 remove 注销）与通道标记（true=DocumentStartScript，
     * false=设备 WebView 不支持该特性、退用 onPageStarted 尽早注入）。伪装只
     * 存在于页面 JS 环境内，没有宿主侧设置要快照恢复——关闭时注销脚本并重载，
     * 页面即回到真实环境。与桌面模式探针、宽视口探针互斥（开一个先关其余）。
     * 同样只存内存、不持久化，App 重启清零。
     */
    private WebView envSpoofProbeWebView;
    private ScriptHandler envSpoofScriptHandler;
    private boolean envSpoofUseDocStart;
    private boolean envSpoofProbeOn;
    /** 已开启且正等目标 WebView 的 onPageFinished 触发自动扫描 */
    private boolean envSpoofProbeScanArmed;
    /**
     * 全伪装探针（仅 DIAG）的运行时状态：桌面模式探针那套宿主设置（UA / 宽视口 /
     * 概览模式）的快照，加上环境伪装探针那套 document-start 脚本的注册句柄与
     * 通道标记——本探针是前两者的组合（同一 WebView 上同时施加，脚本用
     * FullSpoofProbe.COMBINED_SCRIPT = EnvSpoof 三项 + userAgentData 追加）。
     * 关闭时注销脚本并把设置快照写回。与其余三探针互斥（开一个先关其余）。
     * 同样只存内存、不持久化，App 重启清零。
     */
    private WebView fullSpoofProbeWebView;
    private String fullSpoofSavedUa;
    private boolean fullSpoofSavedWideViewPort;
    private boolean fullSpoofSavedOverviewMode;
    private ScriptHandler fullSpoofScriptHandler;
    private boolean fullSpoofUseDocStart;
    private boolean fullSpoofProbeOn;
    /** 已开启且正等目标 WebView 的 onPageFinished 触发自动扫描 */
    private boolean fullSpoofProbeScanArmed;
    /**
     * 深挖顶部探针（仅 DIAG）的运行时状态：一次性执行、无页面改动，只防
     * 连点重复触发（JS 侧另有 __museTopDigRunning 标志双保险）。回调到达
     * 或调用异常即清零。同样只存内存、不持久化。
     */
    private boolean topDigRunning;
    private String bannerDownloadToken;
    private boolean bannerShowsApkReady;
    private MediaDownloadHelper.SavedMedia lastSavedMedia;
    private AppUpdateHelper.ReleaseInfo availableUpdate;
    private boolean checkingUpdate;
    private Dialog activeUpdateDialog;
    private File pendingInstallApk;
    private AtomicBoolean activeUpdateCancelFlag;
    private final Runnable hideDownloadBannerRunnable = this::hideDownloadBannerAnimated;

    /** 每个账号一个独立 WebView（Profile 只能在 WebView 初始化前设置一次）；按设备内存动态设定常驻上限 */
    private LruAccountRegistry<WebView> webViews = new LruAccountRegistry<>(3);
    private final SparseArray<Boolean> webLoaded = new SparseArray<>();
    /** 主框架加载出错标记（错误遮罩依据），重试成功后清除 */
    private final SparseArray<Boolean> webErrored = new SparseArray<>();
    /** 加载耗时统计起点 */
    private final SparseArray<Long> loadStartAt = new SparseArray<>();
    /** 临时用于捕获 window.open / target="_blank" 的桥接 WebView，防止泄漏 */
    private final Set<WebView> transientPopups = new HashSet<>();
    private WebView currentWebView;
    /** 侧边栏待确认请求：accountId → 最近一轮检测到的待确认请求（运行时状态，不持久化） */
    private final Map<Long, List<PendingRequestDetector.PendingRequest>> pendingByAccount =
            new HashMap<>();
    private boolean pendingPollActive;
    private final Runnable pendingPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!pendingPollActive) return;
            pollPendingRequests();
            mainHandler.postDelayed(this, PendingRequestDetector.POLL_INTERVAL_MS);
        }
    };
    private Context cachedThemedContext;
    private boolean timersPaused;
    private boolean inBackground;
    private boolean delayedEvictPending;
    private long lastLoggedProbeAt;
    private final Runnable delayedEvictRunnable = () -> {
        delayedEvictPending = false;
        if (inBackground && !isFinishing() && !isDestroyed()) {
            AvatarStore.trimMemory();
            AvatarTile.trimMemory();
            BackgroundStore.trimMemory();
            evictInactiveWebViews(true);
        }
    };

    private long editId = -1;
    private long confirmDelId = -1;

    // 账号列表拖动排序状态（长按行开始拖动；拖动期间禁止列表重渲染打断）
    private boolean draggingAccount;
    private View dragRow;
    private int dragStartIndex = -1;
    private int dragTargetIndex = -1;
    private float dragStartRawY;
    private float dragLastRawY;
    private int dragSlotHeight;
    /** 左滑删除：本次触摸的起点与是否已触发（iOS 同款手势，触发后进删除确认态） */
    private float swipeStartRawX;
    private float swipeStartRawY;
    private boolean swipeDeleteFired;
    private EditText renameInput;
    private long splashShownAt;
    private final Runnable hideSplashRunnable = this::hideSplash;
    private ValueCallback<Uri[]> fileCallback;
    private File pendingCameraFile;
    private Uri pendingCameraUri;
    private PermissionRequest pendingPermissionRequest;
    private String[] pendingPermissionResources;
    private boolean fullscreen;
    /** 全屏（侧栏隐藏）态下抽屉被左缘手势临时浮现中：关闭后自动回到隐藏态，不改持久化标记 */
    private boolean drawerPeek;
    private float edgeStartX;
    private float edgeStartY;
    private long edgeDownAt;
    /** 左缘手势方向已判定（横向=唤侧栏，纵向=转交 WebView 滚动） */
    private boolean edgeGestureDecided;
    /** 本次左缘手势已判定为纵向滚动，事件流正整段转发给当前 WebView */
    private boolean edgeForwarding;
    /** 转发模式下补发给 WebView 的按下事件副本（转发或手势结束时回收） */
    private MotionEvent edgeDownEvent;
    private float fabDownRawX;
    private float fabDownRawY;
    private float fabStartTransX;
    private float fabStartTransY;
    private boolean fabDragging;

    /** M4: 登录态分块探测。androidx Profile API 强制主线程调用，无法后台化；
     *  改为主线程分块（每块 20 个账号，块间让出一帧），账号多时不阻塞 UI，脏标记合并请求 */
    private static final int PROBE_CHUNK = 20;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.atomic.AtomicBoolean probeRunning =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicBoolean probeDirty =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private List<Account> probeQueue;
    private int probeIndex;
    private boolean probeChanged;

    private final Runnable probeStep = this::probeStep;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        store = new AccountsStore(this);
        ProxyHelper.init(this);
        darkTheme = store.isDarkTheme();
        AppCompatDelegate.setDefaultNightMode(
                darkTheme ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        LocaleHelper.applyLanguage(store.getLanguage());
        super.onCreate(savedInstanceState);

        safeMode = KernelStore.isSafeMode(this);
        if (!safeMode
                && !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
                && !(WebViewUpgrade.isCompleted() && isUpgradeVersionActive())) {
            showKernelSetup();
            return;
        }
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        setContentView(R.layout.activity_main);
        webViews = new LruAccountRegistry<>(resolveWebViewCapacity());
        checkStoreNotice();
        try {
            profileStore = ProfileStore.getInstance();
        } catch (Throwable t) {
            // 安全模式（系统内核 114）下 ProfileStore 可能不可用；留空，
            // 各处读 Profile 都有 null 保护，账号 WebView 走默认 Profile。
            profileStore = null;
            Log.w("MuseLauncher", "ProfileStore unavailable", t);
        }

        rootFrame = findViewById(R.id.rootFrame);
        drawerLayout = findViewById(R.id.drawerLayout);
        drawerContent = findViewById(R.id.drawerContent);
        applyDrawerWidth();
        rail = findViewById(R.id.rail);
        edgeSwipe = findViewById(R.id.edgeSwipe);
        mainContentArea = findViewById(R.id.mainContentArea);
        btnRailExpand = findViewById(R.id.btnRailExpand);
        btnThemeToggle = findViewById(R.id.btnThemeToggle);
        btnFullscreen = findViewById(R.id.btnFullscreen);
        btnRailAdd = findViewById(R.id.btnRailAdd);
        btnDrawerThemeToggle = findViewById(R.id.btnDrawerThemeToggle);
        btnCollapse = findViewById(R.id.btnCollapse);
        railAvatars = findViewById(R.id.railAvatars);
        accountList = findViewById(R.id.accountList);
        searchBox = findViewById(R.id.searchBox);
        searchIcon = findViewById(R.id.searchIcon);
        searchInput = findViewById(R.id.drawerSearch);
        drawerTitle = findViewById(R.id.drawerTitle);
        drawerEmpty = findViewById(R.id.drawerEmpty);
        accCount = findViewById(R.id.accCount);
        btnAddAccount = findViewById(R.id.btnAddAccount);
        addPlusIcon = findViewById(R.id.addPlusIcon);
        addAccountTitle = findViewById(R.id.addAccountTitle);
        addAccountSub = findViewById(R.id.addAccountSub);
        shieldIcon = findViewById(R.id.shieldIcon);
        drawerFootnote = findViewById(R.id.drawerFootnote);
        webContainer = findViewById(R.id.webContainer);
        errorOverlay = findViewById(R.id.errorOverlay);
        errorTile = findViewById(R.id.errorTile);
        errorTitle = findViewById(R.id.errorTitle);
        errorMsg = findViewById(R.id.errorMsg);
        errorHint = findViewById(R.id.errorHint);
        emptyState = findViewById(R.id.emptyState);
        emptyTile = findViewById(R.id.emptyTile);
        emptyTitle = findViewById(R.id.emptyTitle);
        emptySub = findViewById(R.id.emptySub);
        splash = findViewById(R.id.splash);
        splashTile = findViewById(R.id.splashTile);
        splashName = findViewById(R.id.splashName);
        splashSub = findViewById(R.id.splashSub);
        btnBackToMuse = findViewById(R.id.btnBackToMuse);
        iconBackToMuse = findViewById(R.id.iconBackToMuse);
        textBackToMuse = findViewById(R.id.textBackToMuse);
        webLoadProgress = findViewById(R.id.webLoadProgress);
        fullscreenVideoContainer = findViewById(R.id.fullscreenVideoContainer);
        if (BuildConfig.DIAG) setupDiagScrollProbeButton();
        if (BuildConfig.DIAG) setupDiagStatusCardButton();
        if (BuildConfig.DIAG) setupDiagDesktopModeButton();
        if (BuildConfig.DIAG) setupDiagWideViewportButton();
        if (BuildConfig.DIAG) setupDiagEnvSpoofButton();
        if (BuildConfig.DIAG) setupDiagFullSpoofButton();
        if (BuildConfig.DIAG) setupDiagTopDigButton();
        charmStore = new CharmHarvestStore(new SharedPreferencesStore(this, CharmHarvestStore.PREFS));
        setupThreadStatusCardView();
        downloadBanner = findViewById(R.id.downloadBanner);
        downloadBadge = findViewById(R.id.downloadBadge);
        downloadBadgeIcon = findViewById(R.id.downloadBadgeIcon);
        textDownloadTitle = findViewById(R.id.textDownloadTitle);
        textDownloadSaved = findViewById(R.id.textDownloadSaved);
        downloadProgressBar = findViewById(R.id.downloadProgressBar);
        btnOpenDownload = findViewById(R.id.btnOpenDownload);
        btnGlobalSettings = findViewById(R.id.btnGlobalSettings);
        globalSettingsIcon = findViewById(R.id.globalSettingsIcon);
        globalSettingsTitle = findViewById(R.id.globalSettingsTitle);
        globalSettingsBadge = findViewById(R.id.globalSettingsBadge);
        autoApproveLevel = store.getAutoApproveLevel();
        updateBadgeDot = findViewById(R.id.updateBadgeDot);
        updateVersionSub = findViewById(R.id.updateVersionSub);
        if (downloadBanner != null) {
            downloadBanner.setOnClickListener(v -> {
                if (bannerDownloadToken != null) return;
                if (bannerShowsApkReady && pendingInstallApk != null && pendingInstallApk.exists()) {
                    requestInstallApk(pendingInstallApk);
                } else {
                    openLastDownloadedMedia();
                }
            });
        }
        if (btnOpenDownload != null) {
            btnOpenDownload.setOnClickListener(v -> {
                if (bannerDownloadToken != null) {
                    cancelActiveDownload(bannerDownloadToken);
                } else if (bannerShowsApkReady && pendingInstallApk != null && pendingInstallApk.exists()) {
                    requestInstallApk(pendingInstallApk);
                } else {
                    openLastDownloadedMedia();
                }
            });
        }
        // 启动时异步清理过期拍照缓存与旧版安装包，避免缓存目录膨胀
        downloadExecutor.execute(() -> {
            long now = System.currentTimeMillis();
            ResourcePolicy.cleanupStaleCacheFiles(
                    new File(getCacheDir(), "captures"), now, ResourcePolicy.CAPTURE_CACHE_MAX_AGE_MS);
            ResourcePolicy.cleanupStaleCacheFiles(
                    new File(getCacheDir(), "updates"), now, 0L);
        });
        pickDownloadDirLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocumentTree(), this::onDownloadDirPicked);
        installPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    File apk = pendingInstallApk;
                    if (apk != null && apk.exists() && getPackageManager().canRequestPackageInstalls()) {
                        launchApkInstaller(apk);
                    }
                });
        if (btnPickDownloadDir != null) {
            btnPickDownloadDir.setOnClickListener(v -> openDownloadDirPicker());
        }
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setOnClickListener(v -> resetDownloadDir());
        }
        View.OnClickListener updateClickListener = v -> {
            if (availableUpdate != null) {
                showUpdateDialog(availableUpdate);
            } else {
                checkForUpdates(true);
            }
        };
        if (btnGlobalSettings != null) {
            btnGlobalSettings.setOnClickListener(v -> showGlobalSettingsDialog());
        }
        refreshGlobalSettingsBadgeUi();
        refreshDownloadDirUi();
        refreshUpdateCardUi();
        // 冷启动延迟 3.5 秒自动检查一次更新（距上次成功检查超 6 小时才真查），避免与首屏网页加载争抢带宽
        mainHandler.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && store != null
                    && AppUpdateHelper.shouldAutoCheck(store.getLastUpdateCheckAt(), System.currentTimeMillis())) {
                checkForUpdates(false);
            }
        }, 3500L);
        // 冷启动后延迟 1.2 秒做一次 NAS 账号同步（仅启用时，未启用 NasSync 内部直接返回）
        mainHandler.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && store != null) {
                NasSync.start(syncHost, false);
            }
        }, 1200L);

        btnRailExpand.setOnClickListener(v -> drawerLayout.openDrawer(drawerContent));
        // 与 Windows 版一致：抽屉头部「<」把整个侧边栏（rail + 抽屉入口）收起进入沉浸态；
        // 沉浸态临时浮现抽屉时该按钮变「>」，点它固定侧栏恢复常驻。
        // 单纯关抽屉仍可点遮罩/按返回/选号完成，不依赖这个按钮。
        btnCollapse.setOnClickListener(v -> {
            if (fullscreen) {
                exitFullscreen();
            } else {
                enterFullscreen();
            }
        });
        btnThemeToggle.setOnClickListener(v -> setDarkTheme(!darkTheme, true));
        btnDrawerThemeToggle.setOnClickListener(v -> setDarkTheme(!darkTheme, true));
        btnRailAdd.setOnClickListener(v -> addAccount());
        btnAddAccount.setOnClickListener(v -> addAccount());
        findViewById(R.id.btnEmptyAdd).setOnClickListener(v -> addAccount());
        btnFullscreen.setOnClickListener(v -> enterFullscreen());
        setupBackToMuseButton();
        taskBoardEnabled = store.isTaskBoardEnabled();
        completionSoundEnabled = store.isCompletionSoundEnabled();
        setupBackgroundLayer();
        railTaskWrap = findViewById(R.id.railTaskWrap);
        btnRailTasks = findViewById(R.id.btnRailTasks);
        railTaskBadge = findViewById(R.id.railTaskBadge);
        drawerTabBar = findViewById(R.id.drawerTabBar);
        tabAccounts = findViewById(R.id.tabAccounts);
        tabTasks = findViewById(R.id.tabTasks);
        accountListWrap = findViewById(R.id.accountListWrap);
        taskBoardPanel = findViewById(R.id.taskBoardPanel);
        taskBoardSummary = findViewById(R.id.taskBoardSummary);
        btnClearAllTasks = findViewById(R.id.btnClearAllTasks);
        taskBoardEmpty = findViewById(R.id.taskBoardEmpty);
        taskList = findViewById(R.id.taskList);
        if (btnRailTasks != null) {
            btnRailTasks.setOnClickListener(v -> {
                showingTaskTab = true;
                refreshTaskBoardVisibility();
                renderTaskBoard(true);
                drawerLayout.openDrawer(drawerContent);
            });
        }
        if (tabAccounts != null) {
            tabAccounts.setOnClickListener(v -> {
                showingTaskTab = false;
                refreshTaskBoardVisibility();
            });
        }
        if (tabTasks != null) {
            tabTasks.setOnClickListener(v -> {
                showingTaskTab = true;
                refreshTaskBoardVisibility();
                renderTaskBoard(true);
            });
        }
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setOnClickListener(v -> {
                if (taskBoard.clearAll() > 0) {
                    renderTaskBoard(true);
                    toast(getString(R.string.toast_task_board_cleared));
                }
            });
        }
        drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerOpened(@NonNull View drawerView) {
                if (drawerView == drawerContent && taskBoardEnabled && showingTaskTab && taskListDirty) {
                    renderTaskBoard(true);
                }
                if (drawerView == drawerContent) updateCollapseButton();
            }

            @Override
            public void onDrawerClosed(@NonNull View drawerView) {
                if (drawerView != drawerContent) return;
                if (drawerPeek) {
                    // 临时浮现结束（选号/点遮罩/返回都会走到这里）：
                    // 重新锁住抽屉，rail 保持隐藏，沉浸态不变
                    drawerPeek = false;
                    if (fullscreen) {
                        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
                    }
                }
                updateCollapseButton();
            }
        });
        applyThemeToNativeUi();

        // 加载失败遮罩：重试按钮重新加载当前账号页面
        findViewById(R.id.btnRetry).setOnClickListener(v -> {
            long curId = store.getCurrentId();
            if (currentWebView != null && curId >= 0) {
                webErrored.put((int) curId, false);
                hideErrorOverlay();
                loadStartAt.put((int) curId, SystemClock.uptimeMillis());
                Log.i("MusePerf", "load retry id=" + curId);
                currentWebView.reload();
            }
        });

        // 搜索框：输入即时按名称 + 标签过滤
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                renderAccounts();
            }
        });

        edgeSwipe.setOnTouchListener((v, event) -> {
            // 左缘条只认「横向划入 / 轻点」唤侧栏；纵向滑动是页面滚动，必须整段还给
            // WebView——否则从屏幕左缘起手的滚动会被本条无条件吞掉（部分机型触摸
            // slop 小、手势方向判定更敏感，表现为页面/sheet 列表滚不动）。
            final int touchSlop = ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    edgeStartX = event.getX();
                    edgeStartY = event.getY();
                    edgeDownAt = SystemClock.uptimeMillis();
                    edgeGestureDecided = false;
                    edgeForwarding = false;
                    if (edgeDownEvent != null) edgeDownEvent.recycle();
                    edgeDownEvent = MotionEvent.obtain(event);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (edgeForwarding) {
                        forwardEdgeEventToWebView(event);
                        return true;
                    }
                    if (!edgeGestureDecided) {
                        float mdx = event.getX() - edgeStartX;
                        float mdy = event.getY() - edgeStartY;
                        if (Math.abs(mdy) > touchSlop && Math.abs(mdy) > Math.abs(mdx)) {
                            // 纵向优先：判定为页面滚动，补发 DOWN 后整段转发给 WebView
                            edgeGestureDecided = true;
                            edgeForwarding = true;
                            if (edgeDownEvent != null) {
                                forwardEdgeEventToWebView(edgeDownEvent);
                            }
                            forwardEdgeEventToWebView(event);
                        } else if (Math.abs(mdx) > touchSlop && Math.abs(mdx) > Math.abs(mdy)) {
                            edgeGestureDecided = true; // 横向：本条自己处理，等 UP 判定
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (edgeForwarding) {
                        forwardEdgeEventToWebView(event);
                        edgeForwarding = false;
                        if (edgeDownEvent != null) {
                            edgeDownEvent.recycle();
                            edgeDownEvent = null;
                        }
                        return true;
                    }
                    if (edgeDownEvent != null) {
                        edgeDownEvent.recycle();
                        edgeDownEvent = null;
                    }
                    float dx = event.getX() - edgeStartX;
                    boolean swipeIn = dx > dp(24);
                    boolean tap = Math.abs(dx) < dp(8)
                            && (SystemClock.uptimeMillis() - edgeDownAt) < 500;
                    if (swipeIn || tap) peekSidebar();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL: {
                    if (edgeForwarding) {
                        forwardEdgeEventToWebView(event);
                        edgeForwarding = false;
                    }
                    if (edgeDownEvent != null) {
                        edgeDownEvent.recycle();
                        edgeDownEvent = null;
                    }
                    return true;
                }
                default:
                    return true;
            }
        });

        registerNetworkCallback();

        Intent launchIntent = getIntent();
        boolean shortcutIntent = ShortcutsHelper.isShortcutIntent(launchIntent);
        boolean viaShortcut = savedInstanceState == null && handleShortcutIntent(launchIntent);

        if (!viaShortcut) {
            Long cur = store.getCurrentId();
            if (cur == null || cur < 0 || store.findById(cur) == null) {
                if (store.all().isEmpty()) {
                    renderAccounts();
                } else {
                    switchTo(store.all().get(0).id, false);
                }
            } else {
                switchTo(cur, false);
            }
        }

        // 恢复上次的全屏状态；调试 extra 优先
        if (store.isFullscreen()) enterFullscreen();

        // 调试入口：am start --ez show_drawer true / --el start_account <id> / --ez fullscreen true
        if (savedInstanceState == null && launchIntent != null && !shortcutIntent)
            handleLaunchExtras(launchIntent);
        if (shortcutIntent) consumeShortcutIntent(launchIntent);

        // 无账号时不会建 WebView，直接算启动成功（清启动标记）。
        if (store.all().isEmpty()) {
            markStartupSucceeded();
        }
        if (safeMode) {
            showSafeModeDialog();
        }
    }

    @Override
    protected void onNewIntent(Intent launchIntent) {
        super.onNewIntent(launchIntent);
        setIntent(launchIntent);
        if (store == null || drawerLayout == null) return;
        store.reload();
        boolean shortcutIntent = ShortcutsHelper.isShortcutIntent(launchIntent);
        if (shortcutIntent) {
            handleShortcutIntent(launchIntent);
            consumeShortcutIntent(launchIntent);
        } else if (launchIntent != null) {
            handleLaunchExtras(launchIntent);
        }
    }

    /** 消费一次性启动参数，避免退出全屏/切号后重建 Activity 又重放旧快捷方式。 */
    private void consumeShortcutIntent(Intent intent) {
        Intent consumed = new Intent(intent);
        consumed.removeExtra(ShortcutsHelper.EXTRA_ACCOUNT);
        consumed.removeExtra(ShortcutsHelper.EXTRA_TOKEN);
        consumed.setAction(Intent.ACTION_MAIN);
        setIntent(consumed);
    }

    private boolean handleShortcutIntent(Intent i) {
        if (!ShortcutsHelper.isShortcutIntent(i)) return false;
        Account a = ShortcutsHelper.resolve(store, i);
        if (a == null) {
            toast(getString(R.string.toast_shortcut_invalid));
            return false;
        }
        if (!switchTo(a.id, true)) return false;
        enterFullscreen();
        return true;
    }

    private void handleLaunchExtras(Intent launchIntent) {
        // M1: 调试/自动化参数仅 debug 构建响应；release 对 intent extra 不做任何动作，
        // 避免第三方应用通过显式 intent 操纵账号配置（如改写代理）。
        if (!LaunchCommands.enabled(BuildConfig.DEBUG)) return;
        LaunchCommands cmd = LaunchCommands.fromIntent(launchIntent);
        // 先切账号（switchTo 会关抽屉），再处理全屏/主题，最后开抽屉，保证终态符合预期
        if (cmd.startAccount >= 0 && store.findById(cmd.startAccount) != null) {
            switchTo(cmd.startAccount, true);
        }
        if (cmd.hasDarkTheme) {
            setDarkTheme(cmd.darkTheme, false);
        }
        if (cmd.hasFullscreen) {
            if (cmd.fullscreen) {
                enterFullscreen();
            } else {
                exitFullscreen();
            }
        }
        if (cmd.showDrawer) {
            drawerLayout.openDrawer(drawerContent);
        }
        if (cmd.hasOpenConfig) {
            long cfgId = cmd.openConfigId >= 0 ? cmd.openConfigId : store.getCurrentId();
            if (cfgId >= 0) {
                openConfig(cfgId, cmd.proxyPreset, cmd.proxyAutoTest, cmd.proxySave);
            }
        }
        if (launchIntent != null && launchIntent.getBooleanExtra("preview_update_dialog", false)) {
            AppUpdateHelper.ReleaseInfo sample = new AppUpdateHelper.ReleaseInfo(
                    "v1.4", "1.4", "Muse Launcher v1.4",
                    "• 新增：应用内一键检查更新与代理下载安装\n• 新增：可配置自定义下载目录与悬浮实时进度卡\n• 新增：长按图片保存、顶部渐变加载条与视频真全屏\n• 优化：后台延迟回收与 R8 精简（安装包缩至 1.4 MB）",
                    AppUpdateHelper.RELEASES_WEB_URL, "muse-launcher-v1.4.apk", 1450000L,
                    AppUpdateHelper.RELEASES_WEB_URL);
            availableUpdate = sample;
            refreshUpdateCardUi();
            mainHandler.postDelayed(() -> showUpdateDialog(sample), 300L);
        }
        if (launchIntent != null && launchIntent.getBooleanExtra("preview_context_menu", false)) {
            mainHandler.postDelayed(() -> {
                if (currentWebView != null) {
                    showWebContextMenu(currentWebView, store.getCurrentId(),
                            "https://cdn.muse.ai/assets/generated_poster_2026.png",
                            "https://muse.ai/space/demo");
                }
            }, 300L);
        }
        if (cmd.searchQuery != null) {
            searchInput.setText(cmd.searchQuery);
        }
        if (cmd.dumpAuth) {
            dumpAuthState();
        }
        if (cmd.addAccount) {
            addAccount();
        }
        if (cmd.hasDelAccount && cmd.delAccountId >= 0 && store.findById(cmd.delAccountId) != null) {
            deleteAccount(cmd.delAccountId);
        }
    }

    private void dumpAuthState() {
        if (profileStore == null) return;
        for (Account a : store.all()) {
            Profile p = profileStore.getProfile(profileName(a.id));
            String cookies = null;
            try {
                cookies = p != null ? p.getCookieManager().getCookie("https://muse.ai/") : null;
            } catch (Exception ignored) {
            }
            Log.i("MuseAuth", "acct=" + a.id + " name=" + a.name
                    + " cookies=" + cookieNames(cookies));
            WebView wv = webViews.get(a.id);
            if (wv != null) {
                wv.evaluateJavascript(
                        "(function(){try{return 'LS:'+(Object.keys(localStorage).join(',')||'-')"
                                + "+'|CK:'+document.cookie}catch(e){return 'ERR:'+e}})()",
                        v -> Log.i("MuseAuth", "acct=" + a.id + " js=" + v));
            } else {
                Log.i("MuseAuth", "acct=" + a.id + " js=<no webview>");
            }
        }
    }

    private static String cookieNames(String header) {
        if (header == null) return "null";
        StringBuilder sb = new StringBuilder("[");
        for (String c : header.split(";")) {
            c = c.trim();
            int eq = c.indexOf('=');
            sb.append(eq > 0 ? c.substring(0, eq) : c).append(' ');
        }
        return sb.append(']').toString();
    }

    // ---------- 日夜模式切换（侧栏 + Muse 网页同步） ----------

    private Configuration nightModeConfiguration() {
        Configuration cfg = new Configuration(getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (darkTheme ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return cfg;
    }

    /** 基于当前日夜模式缓存显式配置上下文，避免每次 renderAccounts 重复分配 Context/Resources */
    private Context themedContext() {
        if (cachedThemedContext == null) {
            cachedThemedContext = createConfigurationContext(nightModeConfiguration());
        }
        return cachedThemedContext;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        cachedThemedContext = null;
        applyDrawerWidth();
    }

    /**
     * iOS 抽屉同款宽度：屏幕宽 ×0.72，钳制 260–320dp（iPhone 12 约 281dp，
     * Pro Max 约 310dp）。旋转后 onConfigurationChanged 里重算。
     */
    private void applyDrawerWidth() {
        if (drawerContent == null) return;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int px = Math.round(screenW * 0.72f);
        px = Math.max(dp(260), Math.min(dp(320), px));
        ViewGroup.LayoutParams lp = drawerContent.getLayoutParams();
        if (lp != null && lp.width != px) {
            lp.width = px;
            drawerContent.setLayoutParams(lp);
        }
    }

    private void setDarkTheme(boolean dark, boolean showToast) {
        if (darkTheme == dark) return;
        darkTheme = dark;
        cachedThemedContext = null;
        store.setDarkTheme(dark);
        AppCompatDelegate.setDefaultNightMode(
                dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        applyThemeToNativeUi();
        syncThemeToAllWebViews();
        refreshBackgroundLayer();
        if (showToast) {
            toast(getString(dark ? R.string.toast_theme_dark : R.string.toast_theme_light));
        }
    }

    private void showGlobalSettingsDialog() {
        if (isFinishing() || isDestroyed()) return;
        if (globalSettingsDialog != null && globalSettingsDialog.isShowing()) {
            try { globalSettingsDialog.dismiss(); } catch (Exception ignored) {}
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_global_settings, null);
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.min((int) (getResources().getDisplayMetrics().widthPixels * 0.90f), dp(420));
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        TextView gsThemeSub = content.findViewById(R.id.gsThemeSub);
        TextView gsBtnTheme = content.findViewById(R.id.gsBtnTheme);
        TextView gsLangSub = content.findViewById(R.id.gsLangSub);
        TextView gsBtnLangSystem = content.findViewById(R.id.gsBtnLangSystem);
        TextView gsBtnLangZh = content.findViewById(R.id.gsBtnLangZh);
        TextView gsBtnLangEn = content.findViewById(R.id.gsBtnLangEn);
        TextView gsAutoApproveBadge = content.findViewById(R.id.gsAutoApproveBadge);
        android.widget.RadioGroup gsGroup = content.findViewById(R.id.gsAutoApproveGroup);
        TextView gsDownloadPath = content.findViewById(R.id.gsDownloadPath);
        TextView gsBtnResetDir = content.findViewById(R.id.gsBtnResetDir);
        TextView gsBtnPickDir = content.findViewById(R.id.gsBtnPickDir);
        TextView gsUpdateSub = content.findViewById(R.id.gsUpdateSub);
        TextView gsBtnCheckUpdate = content.findViewById(R.id.gsBtnCheckUpdate);
        TextView gsBtnClose = content.findViewById(R.id.gsBtnClose);

        if (BuildConfig.DIAG) {
            // 诊断版专属入口：正式版 BuildConfig.DIAG=false，整段不执行、界面无此按钮
            ViewGroup gsRoot = content.findViewById(R.id.globalSettingsRoot);
            if (gsRoot != null) {
                Button gsBtnDiag = new Button(tc);
                gsBtnDiag.setText("代理诊断（诊断版）");
                gsBtnDiag.setOnClickListener(v -> {
                    dialog.dismiss();
                    startActivity(new Intent(this, DiagActivity.class));
                });
                LinearLayout.LayoutParams diagLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                diagLp.topMargin = dp(10);
                gsBtnDiag.setLayoutParams(diagLp);
                // 按钮必须进 ScrollView 内部的纵向容器末尾：加到 root 上会成为 ScrollView 的
                // 兄弟节点、被挤出滚动区，真机上根本看不见（v1.5.13-debug1 实证）
                ViewGroup diagParent = null;
                for (int i = 0; i < gsRoot.getChildCount(); i++) {
                    View child = gsRoot.getChildAt(i);
                    if (child instanceof ScrollView) {
                        View inner = ((ScrollView) child).getChildAt(0);
                        if (inner instanceof ViewGroup) diagParent = (ViewGroup) inner;
                        break;
                    }
                }
                if (diagParent != null) diagParent.addView(gsBtnDiag);
                else gsRoot.addView(gsBtnDiag); // 布局结构变了时兜底，别崩
            }
        }

        // 同步主题文案
        if (gsThemeSub != null) {
            gsThemeSub.setText(darkTheme ? R.string.gs_theme_sub_dark : R.string.gs_theme_sub_light);
        }
        if (gsBtnTheme != null) {
            gsBtnTheme.setText(darkTheme ? R.string.gs_theme_btn_to_light : R.string.gs_theme_btn_to_dark);
            gsBtnTheme.setOnClickListener(v -> {
                setDarkTheme(!darkTheme, true);
                dialog.dismiss();
                showGlobalSettingsDialog();
            });
        }

        // 同步界面语言
        String curLang = store.getLanguage();
        if (gsLangSub != null) {
            gsLangSub.setText(LocaleHelper.LANG_ZH.equals(curLang) ? R.string.gs_lang_sub_zh
                    : LocaleHelper.LANG_EN.equals(curLang) ? R.string.gs_lang_sub_en
                    : R.string.gs_lang_sub_system);
        }
        Runnable refreshLangButtons = () -> {
            String active = store.getLanguage();
            Context cardCtx = themedContext();
            styleLangButton(cardCtx, gsBtnLangSystem, LocaleHelper.LANG_SYSTEM.equals(active));
            styleLangButton(cardCtx, gsBtnLangZh, LocaleHelper.LANG_ZH.equals(active));
            styleLangButton(cardCtx, gsBtnLangEn, LocaleHelper.LANG_EN.equals(active));
        };
        refreshLangButtons.run();
        View.OnClickListener langClick = v -> {
            String chosen = v == gsBtnLangZh ? LocaleHelper.LANG_ZH
                    : v == gsBtnLangEn ? LocaleHelper.LANG_EN
                    : LocaleHelper.LANG_SYSTEM;
            if (chosen.equals(store.getLanguage())) return;
            store.setLanguage(chosen);
            dialog.dismiss();
            boolean changed = LocaleHelper.applyLanguage(chosen);
            if (!changed) {
                toast(getString(R.string.toast_language_changed));
            }
        };
        if (gsBtnLangSystem != null) gsBtnLangSystem.setOnClickListener(langClick);
        if (gsBtnLangZh != null) gsBtnLangZh.setOnClickListener(langClick);
        if (gsBtnLangEn != null) gsBtnLangEn.setOnClickListener(langClick);

        // 同步自动审批分级
        final boolean[] suppress = { true };
        int checkId = autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND ? R.id.gsRbL3
                : autoApproveLevel == AutoApproveHelper.LEVEL_MULTI_ACCOUNT ? R.id.gsRbL2
                : autoApproveLevel == AutoApproveHelper.LEVEL_FOREGROUND ? R.id.gsRbL1
                : R.id.gsRbL0;
        if (gsGroup != null) gsGroup.check(checkId);
        if (gsAutoApproveBadge != null) {
            gsAutoApproveBadge.setText(autoApproveLevel == AutoApproveHelper.LEVEL_OFF
                    ? getString(R.string.gs_auto_approve_off)
                    : "L" + autoApproveLevel + " · " + autoApproveLevelShortName(autoApproveLevel));
        }
        suppress[0] = false;
        if (gsGroup != null) {
            gsGroup.setOnCheckedChangeListener((group, checkedId) -> {
                if (suppress[0]) return;
                int chosen = checkedId == R.id.gsRbL3 ? AutoApproveHelper.LEVEL_FULL_BACKGROUND
                        : checkedId == R.id.gsRbL2 ? AutoApproveHelper.LEVEL_MULTI_ACCOUNT
                        : checkedId == R.id.gsRbL1 ? AutoApproveHelper.LEVEL_FOREGROUND
                        : AutoApproveHelper.LEVEL_OFF;
                if (chosen == autoApproveLevel) return;
                if (autoApproveLevel == AutoApproveHelper.LEVEL_OFF && chosen > AutoApproveHelper.LEVEL_OFF) {
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.gs_auto_approve_confirm_title)
                            .setMessage(getString(R.string.gs_auto_approve_confirm_msg,
                                    chosen, autoApproveLevelShortName(chosen)))
                            .setNegativeButton(R.string.btn_cancel, (d, w) -> {
                                suppress[0] = true;
                                group.check(R.id.gsRbL0);
                                suppress[0] = false;
                            })
                            .setPositiveButton(R.string.gs_auto_approve_confirm_ok, (d, w) -> {
                                setAutoApproveLevel(chosen);
                                if (gsAutoApproveBadge != null) {
                                    gsAutoApproveBadge.setText("L" + chosen + " · " + autoApproveLevelShortName(chosen));
                                }
                            })
                            .show();
                } else {
                    setAutoApproveLevel(chosen);
                    if (gsAutoApproveBadge != null) {
                        gsAutoApproveBadge.setText(chosen == AutoApproveHelper.LEVEL_OFF
                                ? getString(R.string.gs_auto_approve_off)
                                : "L" + chosen + " · " + autoApproveLevelShortName(chosen));
                    }
                }
            });
        }

        // 主任务面板（跨账号简报，默认关闭）
        TextView gsTaskBoardSub = content.findViewById(R.id.gsTaskBoardSub);
        TextView gsBtnTaskBoard = content.findViewById(R.id.gsBtnTaskBoard);
        Runnable refreshTaskBoardCard = () -> {
            Context cardCtx = themedContext();
            if (taskBoardEnabled) {
                if (gsTaskBoardSub != null) {
                    gsTaskBoardSub.setText(R.string.gs_task_board_sub_on);
                }
                if (gsBtnTaskBoard != null) {
                    gsBtnTaskBoard.setText(R.string.gs_state_on);
                    gsBtnTaskBoard.setBackground(ContextCompat.getDrawable(cardCtx, R.drawable.bg_blue_btn));
                    gsBtnTaskBoard.setTextColor(0xFFFFFFFF);
                }
            } else {
                if (gsTaskBoardSub != null) {
                    gsTaskBoardSub.setText(R.string.gs_task_board_sub_off);
                }
                if (gsBtnTaskBoard != null) {
                    gsBtnTaskBoard.setText(R.string.gs_state_off);
                    gsBtnTaskBoard.setBackground(ContextCompat.getDrawable(cardCtx, R.drawable.bg_editbtn));
                    gsBtnTaskBoard.setTextColor(ContextCompat.getColor(cardCtx, R.color.btn_gray_text));
                }
            }
        };
        refreshTaskBoardCard.run();
        if (gsBtnTaskBoard != null) {
            gsBtnTaskBoard.setOnClickListener(v -> {
                setTaskBoardEnabled(!taskBoardEnabled);
                refreshTaskBoardCard.run();
            });
        }

        // 任务完成提示音（默认开启）
        TextView gsSoundSub = content.findViewById(R.id.gsSoundSub);
        TextView gsBtnSound = content.findViewById(R.id.gsBtnSound);
        Runnable refreshSoundCard = () -> {
            Context cardCtx = themedContext();
            if (gsSoundSub != null) {
                gsSoundSub.setText(completionSoundEnabled
                        ? R.string.gs_sound_sub_on : R.string.gs_sound_sub_off);
            }
            if (gsBtnSound != null) {
                gsBtnSound.setText(completionSoundEnabled
                        ? R.string.gs_state_on : R.string.gs_state_off);
                gsBtnSound.setBackground(ContextCompat.getDrawable(cardCtx,
                        completionSoundEnabled ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
                gsBtnSound.setTextColor(completionSoundEnabled ? 0xFFFFFFFF
                        : ContextCompat.getColor(cardCtx, R.color.btn_gray_text));
            }
        };
        refreshSoundCard.run();
        if (gsBtnSound != null) {
            gsBtnSound.setOnClickListener(v -> {
                setCompletionSoundEnabled(!completionSoundEnabled);
                refreshSoundCard.run();
            });
        }

        // NAS 账号同步（默认关闭；口令同时作加密口令与传输认证）
        TextView gsSyncStatus = content.findViewById(R.id.gsSyncStatus);
        TextView gsBtnSync = content.findViewById(R.id.gsBtnSync);
        EditText gsSyncKey = content.findViewById(R.id.gsSyncKey);
        EditText gsSyncUser = content.findViewById(R.id.gsSyncUser);
        EditText gsSyncBases = content.findViewById(R.id.gsSyncBases);
        TextView gsBtnSyncNow = content.findViewById(R.id.gsBtnSyncNow);
        syncStatusView = gsSyncStatus;
        if (gsSyncKey != null) gsSyncKey.setText(store.getSyncKey());
        if (gsSyncUser != null) gsSyncUser.setText(store.getSyncUser());
        if (gsSyncBases != null) gsSyncBases.setText(store.getSyncBases());
        Runnable saveSyncFields = () -> {
            if (gsSyncKey != null) store.setSyncKey(gsSyncKey.getText().toString().trim());
            if (gsSyncUser != null) store.setSyncUser(gsSyncUser.getText().toString());
            if (gsSyncBases != null) store.setSyncBases(gsSyncBases.getText().toString());
        };
        Runnable refreshSyncCard = () -> {
            Context cardCtx = themedContext();
            boolean on = store.isSyncEnabled();
            if (gsSyncStatus != null) gsSyncStatus.setText(syncStatusText());
            if (gsBtnSync != null) {
                gsBtnSync.setText(on ? R.string.gs_state_on : R.string.gs_state_off);
                gsBtnSync.setBackground(ContextCompat.getDrawable(cardCtx,
                        on ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
                gsBtnSync.setTextColor(on ? 0xFFFFFFFF
                        : ContextCompat.getColor(cardCtx, R.color.btn_gray_text));
            }
        };
        refreshSyncCard.run();
        if (gsBtnSync != null) {
            gsBtnSync.setOnClickListener(v -> {
                saveSyncFields.run();
                boolean on = !store.isSyncEnabled();
                store.setSyncEnabled(on);
                if (on) {
                    NasSync.stampForFirstEnable(store);
                    NasSync.start(syncHost, false);
                }
                refreshSyncCard.run();
            });
        }
        if (gsBtnSyncNow != null) {
            gsBtnSyncNow.setOnClickListener(v -> {
                saveSyncFields.run();
                if (!store.isSyncEnabled()) store.setSyncEnabled(true);
                NasSync.stampForFirstEnable(store);
                NasSync.start(syncHost, true);
            });
        }
        dialog.setOnDismissListener(d -> {
            saveSyncFields.run();
            if (updateProxyField != null) {
                store.setUpdateProxy(updateProxyField.getText().toString());
                updateProxyField = null;
            }
            if (syncStatusView == gsSyncStatus) syncStatusView = null;
        });

        // 全局代理检测（结果只存内存，重开弹窗按上次结果重绘）
        proxyCheckSubView = content.findViewById(R.id.gsProxyCheckSub);
        proxyCheckBtnView = content.findViewById(R.id.gsBtnProxyCheck);
        proxyCheckSummaryView = content.findViewById(R.id.gsProxyCheckSummary);
        proxyCheckResultsView = content.findViewById(R.id.gsProxyCheckResults);
        renderProxyCheckCard();
        if (proxyCheckBtnView != null) {
            proxyCheckBtnView.setOnClickListener(v -> startProxyCheck());
        }

        // 同步下载目录
        String treeUri = store.getDownloadTreeUri();
        boolean hasCustomDir = treeUri != null && !treeUri.isEmpty();
        if (gsDownloadPath != null) {
            gsDownloadPath.setText(hasCustomDir
                    ? MediaDownloadHelper.formatTreeUriDisplay(treeUri)
                    : getString(R.string.drawer_download_dir_default));
        }
        if (gsBtnResetDir != null) {
            gsBtnResetDir.setVisibility(hasCustomDir ? View.VISIBLE : View.GONE);
            gsBtnResetDir.setOnClickListener(v -> {
                resetDownloadDir();
                if (gsDownloadPath != null) gsDownloadPath.setText(R.string.drawer_download_dir_default);
                gsBtnResetDir.setVisibility(View.GONE);
            });
        }
        if (gsBtnPickDir != null) {
            gsBtnPickDir.setOnClickListener(v -> {
                dialog.dismiss();
                openDownloadDirPicker();
            });
        }

        // 同步版本更新
        if (gsUpdateSub != null) {
            gsUpdateSub.setText(availableUpdate != null
                    ? getString(R.string.drawer_update_available, availableUpdate.versionName)
                    : getString(R.string.drawer_update_current, BuildConfig.VERSION_NAME));
        }
        EditText gsUpdateProxy = content.findViewById(R.id.gsUpdateProxy);
        updateProxyField = gsUpdateProxy;
        if (gsUpdateProxy != null) gsUpdateProxy.setText(store.getUpdateProxy());
        if (gsBtnCheckUpdate != null) {
            if (availableUpdate != null) {
                gsBtnCheckUpdate.setText(R.string.drawer_update_go);
                gsBtnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn_ok));
                gsBtnCheckUpdate.setTextColor(Color.WHITE);
            }
            gsBtnCheckUpdate.setOnClickListener(v -> {
                // 先落盘更新代理再关弹窗：dismiss 的保存回调是异步派发的，抢在检查前写好
                if (gsUpdateProxy != null) store.setUpdateProxy(gsUpdateProxy.getText().toString());
                dialog.dismiss();
                if (availableUpdate != null) showUpdateDialog(availableUpdate);
                else checkForUpdates(true);
            });
        }

        if (gsBtnClose != null) gsBtnClose.setOnClickListener(v -> dialog.dismiss());
        globalSettingsDialog = dialog;
        dialog.show();
    }

    private boolean shouldKeepInactiveWebViewAlive(long accountId) {
        return autoApproveLevel >= AutoApproveHelper.LEVEL_MULTI_ACCOUNT
                || (taskBoardEnabled && taskBoard.hasRunningTask(accountId))
                // 只开铃声不开面板时任务面板存储是空的，改用探针事件维护的活跃集合保活，
                // 否则后台页被 onPause 后探针轮询停摆，完成事件要等切回去才补响
                || (completionSoundEnabled && probeActiveAccounts.contains(accountId));
    }

    private void setAutoApproveLevel(int level) {
        int clamped = AutoApproveHelper.clampLevel(level);
        autoApproveLevel = clamped;
        store.setAutoApproveLevel(clamped);
        refreshGlobalSettingsBadgeUi();
        String js = AutoApproveHelper.buildSyncScript(clamped);
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            long accId = en.getKey();
            WebView wv = en.getValue();
            if (wv == null) continue;
            if (wv != currentWebView) {
                boolean keepAlive = shouldKeepInactiveWebViewAlive(accId);
                wv.setVisibility(keepAlive ? View.INVISIBLE : View.GONE);
                if (keepAlive) wv.onResume();
                else wv.onPause();
            }
            if (wv.getUrl() == null || MuseUrlHelper.isMusePage(wv.getUrl())) {
                wv.evaluateJavascript(js, null);
            }
        }
        if (clamped == AutoApproveHelper.LEVEL_OFF) {
            toast(getString(R.string.toast_auto_approve_off));
        } else {
            toast(getString(R.string.toast_auto_approve_set, clamped, autoApproveLevelShortName(clamped)));
        }
    }

    private void styleLangButton(Context ctx, TextView btn, boolean selected) {
        if (btn == null) return;
        btn.setBackground(ContextCompat.getDrawable(ctx, selected ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btn.setTextColor(selected ? 0xFFFFFFFF : ContextCompat.getColor(ctx, R.color.btn_gray_text));
    }

    private String autoApproveLevelShortName(int level) {
        switch (AutoApproveHelper.clampLevel(level)) {
            case AutoApproveHelper.LEVEL_FOREGROUND:
                return getString(R.string.gs_auto_approve_short_l1);
            case AutoApproveHelper.LEVEL_MULTI_ACCOUNT:
                return getString(R.string.gs_auto_approve_short_l2);
            case AutoApproveHelper.LEVEL_FULL_BACKGROUND:
                return getString(R.string.gs_auto_approve_short_l3);
            default:
                return getString(R.string.gs_auto_approve_short_l0);
        }
    }

    private String localizeTaskText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        switch (raw) {
            case "新对话任务":
                return getString(R.string.task_default_title_new);
            case "重新生成任务":
                return getString(R.string.task_default_title_regen);
            case "等待审批":
                return getString(R.string.task_default_title_waiting);
            case "正在生成回复…":
                return getString(R.string.task_default_summary_generating);
            case "等待审核确认":
                return getString(R.string.task_default_summary_waiting);
            case "回复已完成":
                return getString(R.string.task_default_summary_done);
            case "页面已休眠回收，点击查看最新状态":
                return getString(R.string.task_default_summary_evicted);
            default:
                return raw;
        }
    }

    private void setTaskBoardEnabled(boolean enabled) {
        if (taskBoardEnabled == enabled) return;
        taskBoardEnabled = enabled;
        store.setTaskBoardEnabled(enabled);
        if (!enabled) {
            showingTaskTab = false;
            taskBoard.clearAll();
        }
        String js = TaskProbeHelper.buildSyncScript(isProbeEnabled());
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            long accId = en.getKey();
            WebView wv = en.getValue();
            if (wv == null) continue;
            if (wv != currentWebView && !shouldKeepInactiveWebViewAlive(accId)) {
                wv.setVisibility(View.GONE);
                wv.onPause();
            }
            if (wv.getUrl() == null || MuseUrlHelper.isMusePage(wv.getUrl())) {
                wv.evaluateJavascript(js, null);
            }
        }
        refreshTaskBoardVisibility();
        renderTaskBoard();
        refreshGlobalSettingsBadgeUi();
        toast(getString(enabled ? R.string.toast_task_board_on : R.string.toast_task_board_off));
    }

    /** 任务探针的启用条件：任务面板与完成铃声共用同一套完成事件，任一开启即注入 */
    private boolean isProbeEnabled() {
        return taskBoardEnabled || completionSoundEnabled;
    }

    private void setCompletionSoundEnabled(boolean enabled) {
        if (completionSoundEnabled == enabled) return;
        completionSoundEnabled = enabled;
        store.setCompletionSoundEnabled(enabled);
        String js = TaskProbeHelper.buildSyncScript(isProbeEnabled());
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            WebView wv = en.getValue();
            if (wv == null) continue;
            if (wv.getUrl() == null || MuseUrlHelper.isMusePage(wv.getUrl())) {
                wv.evaluateJavascript(js, null);
            }
        }
        toast(getString(enabled ? R.string.toast_sound_on : R.string.toast_sound_off));
    }

    /** 完成事件到达时响铃（与任务面板是否开启无关，后台账号同样响）；同对话短时重复事件去重 */
    private void maybePlayCompletionSound(long accountId, String chatUrl) {
        if (!completionSoundEnabled) return;
        String key = accountId + "|" + (chatUrl != null ? chatUrl : "");
        long now = System.currentTimeMillis();
        Long last = lastCompletionSoundAt.get(key);
        if (last != null && now - last < 15_000L) return;
        lastCompletionSoundAt.put(key, now);
        CompletionSoundPlayer.play(this);
    }

    // ---------- NAS 账号同步（NasSync 的宿主回调） ----------

    private final NasSync.Host syncHost = new NasSync.Host() {
        @Override
        public AccountsStore store() {
            return store;
        }

        @Override
        public Context context() {
            return MainActivity.this;
        }

        @Override
        public Map<Long, String> readLiveCookies() {
            Map<Long, String> out = new HashMap<>();
            if (profileStore == null) return out;
            for (Account a : store.all()) {
                try {
                    Profile p = profileStore.getProfile(profileName(a.id));
                    if (p == null) continue; // 档案还没建出来：CK 未知，不放进 map
                    String cookies = p.getCookieManager().getCookie("https://muse.ai/");
                    if (cookies != null) out.put(a.id, cookies);
                } catch (Exception ignored) {
                }
            }
            return out;
        }

        @Override
        public void handleRemovedAccounts(Set<Long> localIds) {
            // 数据层（存储/档案/背景）已由 NasSync 处理，这里只清 UI 侧资源，与 deleteAccount 对齐
            for (long id : localIds) {
                WebView wv = webViews.remove(id);
                if (wv != null) {
                    if (wv == currentWebView) currentWebView = null;
                    webLoaded.remove((int) id);
                    destroyWebView(wv);
                }
                ShortcutsHelper.disable(MainActivity.this, id);
                probeActiveAccounts.remove(id);
                taskBoard.removeByAccount(id);
            }
            renderTaskBoard();
            long cur = store.getCurrentId();
            if (cur >= 0) switchTo(cur, true);
            else updateBackToMuseButton();
        }

        @Override
        public void dataChanged() {
            // 拖动排序/重命名/删除确认进行中时不重建列表（拖完/操作完会自行刷新），避免打断交互
            renderAccountsIfIdle();
            refreshLogged(true);
            refreshBackgroundLayer();
        }

        @Override
        public void finished(String error, boolean manual) {
            refreshSyncStatusView();
            if (manual) {
                toast(error == null ? getString(R.string.toast_sync_ok)
                        : getString(R.string.toast_sync_failed, error));
            }
        }
    };

    private void refreshSyncStatusView() {
        if (syncStatusView != null) syncStatusView.setText(syncStatusText());
    }

    private String syncStatusText() {
        if (store == null || !store.isSyncEnabled()) return getString(R.string.gs_sync_status_off);
        String err = store.getSyncLastError();
        if (err != null && !err.isEmpty()) return getString(R.string.gs_sync_status_error, err);
        long at = store.getSyncLastAt();
        if (at <= 0) return getString(R.string.gs_sync_status_never);
        String text = getString(R.string.gs_sync_status_ok,
                new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                        .format(new java.util.Date(at)));
        String note = store.getSyncLastNote();
        if (note != null && !note.isEmpty()) text += " · " + note;
        return text;
    }

    // ---------- 全局代理检测 ----------

    /** 开始一轮检测：全部账号 × 家里/外面地址，5 路并发；未配置的地址直接记未配置不发请求 */
    private void startProxyCheck() {
        if (!proxyCheckRunning.compareAndSet(false, true)) return;
        final List<Account> accounts = new ArrayList<>(store.all());
        int total = 0;
        for (Account a : accounts) {
            if (!a.proxyHome.trim().isEmpty()) total++;
            if (!a.proxyOutside.trim().isEmpty()) total++;
        }
        final int totalChecks = total;
        if (proxyCheckBtnView != null) {
            proxyCheckBtnView.setEnabled(false);
            proxyCheckBtnView.setAlpha(0.5f);
            proxyCheckBtnView.setText(getString(R.string.gs_proxy_check_running, 0, totalChecks));
        }
        if (totalChecks == 0) {
            finishProxyCheck(accounts, new HashMap<>(), new HashMap<>());
            return;
        }
        final java.util.concurrent.atomic.AtomicInteger doneCount =
                new java.util.concurrent.atomic.AtomicInteger();
        final Map<Long, ProxyChecker.Result> homeResults = new ConcurrentHashMap<>();
        final Map<Long, ProxyChecker.Result> outsideResults = new ConcurrentHashMap<>();
        ExecutorService pool = new ThreadPoolExecutor(5, 5, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>());
        for (final Account a : accounts) {
            if (!a.proxyHome.trim().isEmpty()) {
                pool.execute(() -> {
                    homeResults.put(a.id, ProxyChecker.check(a.proxyHome));
                    onProxyCheckProgress(doneCount.incrementAndGet(), totalChecks,
                            accounts, homeResults, outsideResults);
                });
            }
            if (!a.proxyOutside.trim().isEmpty()) {
                pool.execute(() -> {
                    outsideResults.put(a.id, ProxyChecker.check(a.proxyOutside));
                    onProxyCheckProgress(doneCount.incrementAndGet(), totalChecks,
                            accounts, homeResults, outsideResults);
                });
            }
        }
        pool.shutdown();
    }

    private void onProxyCheckProgress(int done, int total, List<Account> accounts,
                                      Map<Long, ProxyChecker.Result> homeResults,
                                      Map<Long, ProxyChecker.Result> outsideResults) {
        if (done < total) {
            runOnUiThread(() -> {
                if (proxyCheckBtnView != null) {
                    proxyCheckBtnView.setText(
                            getString(R.string.gs_proxy_check_running, done, total));
                }
            });
        } else {
            runOnUiThread(() -> finishProxyCheck(accounts, homeResults, outsideResults));
        }
    }

    /** 主线程：汇总一轮结果存内存并重绘卡片（生效地址按模式 + 家里实测结果走 ProxyResolver） */
    private void finishProxyCheck(List<Account> accounts,
                                  Map<Long, ProxyChecker.Result> homeResults,
                                  Map<Long, ProxyChecker.Result> outsideResults) {
        proxyCheckRunning.set(false);
        List<ProxyCheckRow> rows = new ArrayList<>();
        for (Account a : accounts) {
            ProxyChecker.Result home = a.proxyHome.trim().isEmpty()
                    ? ProxyChecker.Result.notConfigured()
                    : homeResults.getOrDefault(a.id, ProxyChecker.Result.notConfigured());
            ProxyChecker.Result outside = a.proxyOutside.trim().isEmpty()
                    ? ProxyChecker.Result.notConfigured()
                    : outsideResults.getOrDefault(a.id, ProxyChecker.Result.notConfigured());
            rows.add(new ProxyCheckRow(a.name, home, outside,
                    ProxyChecker.effectiveSource(a, home)));
        }
        lastProxyCheckRows = rows;
        lastProxyCheckAt = System.currentTimeMillis();
        renderProxyCheckCard();
    }

    /** 按当前状态重绘检测卡片：上次检测时间、按钮态、汇总行与逐账号结果（弹窗重开时也走这里） */
    private void renderProxyCheckCard() {
        if (proxyCheckSubView != null) {
            proxyCheckSubView.setText(lastProxyCheckAt > 0
                    ? getString(R.string.gs_proxy_check_sub_at,
                    new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                            .format(new java.util.Date(lastProxyCheckAt)))
                    : getString(R.string.gs_proxy_check_sub_never));
        }
        if (proxyCheckBtnView != null && !proxyCheckRunning.get()) {
            proxyCheckBtnView.setEnabled(true);
            proxyCheckBtnView.setAlpha(1f);
            proxyCheckBtnView.setText(R.string.gs_proxy_check_start);
        }
        if (proxyCheckSummaryView == null || proxyCheckResultsView == null) return;
        if (lastProxyCheckRows == null) {
            proxyCheckSummaryView.setVisibility(View.GONE);
            proxyCheckResultsView.removeAllViews();
            return;
        }
        int ok = 0;
        int total = 0;
        for (ProxyCheckRow row : lastProxyCheckRows) {
            for (ProxyChecker.Result r : new ProxyChecker.Result[]{row.home, row.outside}) {
                if (r.status != ProxyChecker.Status.NOT_CONFIGURED) {
                    total++;
                    if (r.status == ProxyChecker.Status.OK) ok++;
                }
            }
        }
        proxyCheckSummaryView.setText(getString(R.string.gs_proxy_check_summary, ok, total));
        proxyCheckSummaryView.setVisibility(View.VISIBLE);
        proxyCheckResultsView.removeAllViews();
        Context rowCtx = themedContext();
        for (ProxyCheckRow row : lastProxyCheckRows) {
            TextView tv = new TextView(rowCtx);
            tv.setText(proxyCheckRowText(row));
            tv.setTextColor(ContextCompat.getColor(rowCtx, R.color.text_primary));
            tv.setTextSize(11.5f);
            tv.setPadding(0, dp(2), 0, dp(2));
            proxyCheckResultsView.addView(tv);
        }
    }

    private CharSequence proxyCheckRowText(ProxyCheckRow row) {
        String eff = ProxyResolver.SOURCE_HOME.equals(row.effectiveSource)
                ? getString(R.string.gs_proxy_check_home)
                : ProxyResolver.SOURCE_OUTSIDE.equals(row.effectiveSource)
                ? getString(R.string.gs_proxy_check_outside)
                : getString(R.string.gs_proxy_check_none);
        String text = row.name
                + " | " + getString(R.string.gs_proxy_check_home) + ": " + proxyResultText(row.home)
                + " | " + getString(R.string.gs_proxy_check_outside) + ": " + proxyResultText(row.outside)
                + " | " + getString(R.string.gs_proxy_check_effective) + ": " + eff;
        SpannableString ss = new SpannableString(text);
        Context ctx = themedContext();
        int green = ContextCompat.getColor(ctx, R.color.green);
        int red = ContextCompat.getColor(ctx, R.color.del_btn_bg);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '✓' || c == '✗') {
                ss.setSpan(new ForegroundColorSpan(c == '✓' ? green : red), i, i + 1,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return ss;
    }

    private String proxyResultText(ProxyChecker.Result r) {
        if (r == null || r.status == ProxyChecker.Status.NOT_CONFIGURED) {
            return getString(R.string.gs_proxy_check_not_set);
        }
        if (r.status == ProxyChecker.Status.OK) {
            StringBuilder sb = new StringBuilder("✓ ").append(r.latencyMs).append("ms");
            if (!r.ip.isEmpty()) sb.append(" · ").append(r.ip);
            if (!r.loc.isEmpty()) sb.append(" · ").append(r.loc);
            return sb.toString();
        }
        return "✗ " + proxyFailText(r);
    }

    private String proxyFailText(ProxyChecker.Result r) {
        switch (r.reason) {
            case TIMEOUT:
                return getString(R.string.gs_proxy_fail_timeout);
            case REFUSED:
                return getString(R.string.gs_proxy_fail_refused);
            case AUTH:
                return getString(R.string.gs_proxy_fail_auth);
            case DNS:
                return getString(R.string.gs_proxy_fail_dns);
            case TLS:
                return getString(R.string.gs_proxy_fail_tls);
            case HTTP:
                return getString(R.string.gs_proxy_fail_http, r.httpCode);
            case UNSUPPORTED:
                return getString(R.string.gs_proxy_fail_unsupported);
            default:
                return getString(R.string.gs_proxy_fail_network);
        }
    }

    /** 在 webContainer 最底层铺背景图层（图 + 主题色遮罩），WebView 后续 addView 都在其上 */
    private void setupBackgroundLayer() {
        if (webContainer == null) return;
        backgroundImageView = new ImageView(this);
        backgroundImageView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        backgroundImageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backgroundImageView.setVisibility(View.GONE);
        backgroundScrimView = new View(this);
        backgroundScrimView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        backgroundScrimView.setVisibility(View.GONE);
        webContainer.addView(backgroundImageView, 0);
        webContainer.addView(backgroundScrimView, 1);
    }

    /**
     * 按当前账号刷新背景层：有自定义背景时显示图片 + 主题色半透明遮罩，
     * 并把当前 WebView 底色设透明（页面侧透明样式由 onPageFinished 注入）；
     * 无背景时隐藏图层并恢复 WebView 底色。切换账号 / 主题 / 配置保存后调用。
     */
    private void refreshBackgroundLayer() {
        if (backgroundImageView == null || backgroundScrimView == null) return;
        Account cur = store != null ? store.findById(store.getCurrentId()) : null;
        WebView wv = currentWebView;
        android.graphics.Bitmap bmp = null;
        if (cur != null && cur.hasBackground && wv != null) {
            bmp = BackgroundStore.load(this, cur.id);
        }
        if (bmp != null && wv != null) {
            backgroundImageView.setImageBitmap(bmp);
            backgroundImageView.setVisibility(View.VISIBLE);
            int scrim = androidx.core.graphics.ColorUtils.setAlphaComponent(
                    ContextCompat.getColor(themedContext(), R.color.chat_bg),
                    BackgroundHelper.SCRIM_ALPHA);
            backgroundScrimView.setBackgroundColor(scrim);
            backgroundScrimView.setVisibility(View.VISIBLE);
            wv.setBackgroundColor(Color.TRANSPARENT);
            String url = wv.getUrl();
            if (url == null || MuseUrlHelper.isMusePage(url)) {
                wv.evaluateJavascript(BackgroundHelper.buildApplyScript(), null);
            }
        } else {
            backgroundImageView.setVisibility(View.GONE);
            backgroundImageView.setImageBitmap(null);
            backgroundScrimView.setVisibility(View.GONE);
            if (wv != null) {
                wv.setBackgroundColor(ContextCompat.getColor(themedContext(), R.color.chat_bg));
                String url = wv.getUrl();
                if (url == null || MuseUrlHelper.isMusePage(url)) {
                    wv.evaluateJavascript(BackgroundHelper.buildRemoveScript(), null);
                }
            }
        }
    }

    private void refreshGlobalSettingsBadgeUi() {
        if (globalSettingsBadge == null) return;
        if (autoApproveLevel > AutoApproveHelper.LEVEL_OFF && taskBoardEnabled) {
            globalSettingsBadge.setText(getString(R.string.gs_badge_both, autoApproveLevel));
            globalSettingsBadge.setVisibility(View.VISIBLE);
        } else if (autoApproveLevel > AutoApproveHelper.LEVEL_OFF) {
            globalSettingsBadge.setText(getString(R.string.gs_badge_approve, autoApproveLevel));
            globalSettingsBadge.setVisibility(View.VISIBLE);
        } else if (taskBoardEnabled) {
            globalSettingsBadge.setText(R.string.gs_badge_task);
            globalSettingsBadge.setVisibility(View.VISIBLE);
        } else {
            globalSettingsBadge.setVisibility(View.GONE);
        }
    }

    private void applyThemeToNativeUi() {
        Context tc = themedContext();
        int bg = ContextCompat.getColor(tc, R.color.bg);
        int chatBg = ContextCompat.getColor(tc, R.color.chat_bg);
        int railBg = ContextCompat.getColor(tc, R.color.rail_bg);
        int drawerBg = ContextCompat.getColor(tc, R.color.drawer_bg);
        int splashBg = ContextCompat.getColor(tc, R.color.splash_bg);
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int textDim = ContextCompat.getColor(tc, R.color.text_dim);
        int iconPrimary = ContextCompat.getColor(tc, R.color.icon_primary);
        int iconSearch = ContextCompat.getColor(tc, R.color.icon_search);
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int fabText = ContextCompat.getColor(tc, R.color.fab_text);

        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(bg);
            window.setNavigationBarColor(bg);
            WindowInsetsControllerCompat insets =
                    WindowCompat.getInsetsController(window, window.getDecorView());
            if (insets != null) {
                insets.setAppearanceLightStatusBars(!darkTheme);
                insets.setAppearanceLightNavigationBars(!darkTheme);
            }
        }

        if (rootFrame != null) rootFrame.setBackgroundColor(bg);
        if (drawerLayout != null) drawerLayout.setBackgroundColor(bg);
        if (rail != null) rail.setBackgroundColor(railBg);
        if (drawerContent != null) {
            // iOS 同款磨砂抽屉：半透明底（drawerBg 本身带透明度）+ 右侧大圆角。
            // 注：Android 没有 Liquid Glass，这里用半透明 + DrawerLayout 遮罩近似磨砂；
            // RenderEffect 真模糊只支持 API 31+ 且盖在实时 WebView 上开销大，不用。
            GradientDrawable drawerBgDrawable = new GradientDrawable();
            drawerBgDrawable.setColor(drawerBg);
            drawerBgDrawable.setCornerRadii(new float[]{0, 0, dp(24), dp(24), dp(24), dp(24), 0, 0});
            drawerContent.setBackground(drawerBgDrawable);
        }
        if (mainContentArea != null) mainContentArea.setBackgroundColor(chatBg);
        if (webContainer != null) webContainer.setBackgroundColor(chatBg);
        if (emptyState != null) emptyState.setBackgroundColor(chatBg);
        if (errorOverlay != null) errorOverlay.setBackgroundColor(chatBg);
        if (splash != null) splash.setBackgroundColor(splashBg);

        int toggleIcon = darkTheme ? R.drawable.ic_sun : R.drawable.ic_moon;
        String toggleCd = getString(darkTheme ? R.string.cd_theme_to_light : R.string.cd_theme_to_dark);
        ColorStateList iconPrimaryTint = ColorStateList.valueOf(iconPrimary);
        ColorStateList iconSearchTint = ColorStateList.valueOf(iconSearch);
        ColorStateList blueTint = ColorStateList.valueOf(blue);

        if (btnRailExpand != null) {
            btnRailExpand.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnRailExpand.setImageTintList(iconPrimaryTint);
        }
        if (btnThemeToggle != null) {
            btnThemeToggle.setImageResource(toggleIcon);
            btnThemeToggle.setContentDescription(toggleCd);
            btnThemeToggle.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnThemeToggle.setImageTintList(iconPrimaryTint);
        }
        if (btnFullscreen != null) {
            btnFullscreen.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnFullscreen.setImageTintList(iconPrimaryTint);
        }
        if (btnRailAdd != null) {
            btnRailAdd.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_add));
            btnRailAdd.setImageTintList(blueTint);
        }
        if (btnDrawerThemeToggle != null) {
            btnDrawerThemeToggle.setImageResource(toggleIcon);
            btnDrawerThemeToggle.setContentDescription(toggleCd);
            btnDrawerThemeToggle.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnDrawerThemeToggle.setImageTintList(iconPrimaryTint);
        }
        if (btnCollapse != null) {
            btnCollapse.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnCollapse.setImageTintList(iconPrimaryTint);
        }
        if (drawerTitle != null) drawerTitle.setTextColor(textPrimary);
        if (accCount != null) accCount.setTextColor(textMuted);
        if (searchBox != null) searchBox.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_search));
        if (searchIcon != null) searchIcon.setImageTintList(iconSearchTint);
        if (searchInput != null) {
            searchInput.setTextColor(textPrimary);
            searchInput.setHintTextColor(textDim);
        }
        if (drawerEmpty instanceof TextView) ((TextView) drawerEmpty).setTextColor(textMuted);
        if (btnAddAccount != null) {
            btnAddAccount.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_addcard));
        }
        if (addPlusIcon != null) addPlusIcon.setImageTintList(blueTint);
        if (addAccountTitle != null) addAccountTitle.setTextColor(textPrimary);
        if (addAccountSub != null) addAccountSub.setTextColor(textMuted);
        if (shieldIcon != null) shieldIcon.setImageTintList(iconSearchTint);
        if (drawerFootnote != null) drawerFootnote.setTextColor(textMuted);

        if (emptyTile != null) emptyTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (emptyTitle != null) emptyTitle.setTextColor(textPrimary);
        if (emptySub != null) emptySub.setTextColor(textMuted);
        if (splashTile != null) splashTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (splashName != null) splashName.setTextColor(textPrimary);
        if (splashSub != null) splashSub.setTextColor(textMuted);
        if (errorTile != null) errorTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (errorTitle != null) errorTitle.setTextColor(textPrimary);
        if (errorMsg != null) errorMsg.setTextColor(textMuted);
        if (errorHint != null) errorHint.setTextColor(textMuted);

        if (btnBackToMuse != null) {
            btnBackToMuse.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_fab_muse));
        }
        if (iconBackToMuse != null) iconBackToMuse.setImageTintList(blueTint);
        if (textBackToMuse != null) textBackToMuse.setTextColor(fabText);
        if (downloadBanner != null) {
            downloadBanner.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_banner));
        }
        if (textDownloadTitle != null) textDownloadTitle.setTextColor(fabText);
        if (textDownloadSaved != null) textDownloadSaved.setTextColor(textMuted);
        if (downloadProgressBar != null) {
            downloadProgressBar.setProgressDrawable(
                    ContextCompat.getDrawable(tc, R.drawable.bg_download_progress));
        }
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        if (downloadBadge != null && downloadBadgeIcon != null) {
            boolean active = bannerDownloadToken != null;
            downloadBadge.setBackground(ContextCompat.getDrawable(tc,
                    active ? R.drawable.bg_download_badge_active : R.drawable.bg_download_badge_done));
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(active ? blue : Color.WHITE));
        }
        if (btnOpenDownload != null) {
            boolean active = bannerDownloadToken != null;
            btnOpenDownload.setBackground(ContextCompat.getDrawable(tc,
                    active ? R.drawable.bg_pill_btn_muted : R.drawable.bg_pill_btn_primary));
            btnOpenDownload.setTextColor(active ? btnGrayText : Color.WHITE);
        }
        View bottomDivider = findViewById(R.id.drawerBottomDivider);
        if (bottomDivider != null) {
            bottomDivider.setBackgroundColor(ContextCompat.getColor(tc, R.color.line));
        }
        if (btnGlobalSettings != null) {
            btnGlobalSettings.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (globalSettingsIcon != null) globalSettingsIcon.setImageTintList(ColorStateList.valueOf(textMuted));
        if (globalSettingsTitle != null) globalSettingsTitle.setTextColor(textPrimary);
        if (globalSettingsBadge != null) globalSettingsBadge.setTextColor(blue);
        refreshGlobalSettingsBadgeUi();
        if (downloadDirCard != null) {
            downloadDirCard.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (downloadDirTitle != null) downloadDirTitle.setTextColor(textPrimary);
        if (downloadDirPath != null) downloadDirPath.setTextColor(textMuted);
        if (btnPickDownloadDir != null) {
            btnPickDownloadDir.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnPickDownloadDir.setTextColor(btnGrayText);
        }
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnResetDownloadDir.setTextColor(btnGrayText);
        }
        if (btnRailTasks != null) {
            btnRailTasks.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnRailTasks.setImageTintList(ColorStateList.valueOf(iconPrimary));
        }
        if (taskBoardSummary != null) taskBoardSummary.setTextColor(textMuted);
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnClearAllTasks.setTextColor(btnGrayText);
        }
        if (taskBoardEmpty != null) taskBoardEmpty.setTextColor(textMuted);
        refreshTaskBoardVisibility();
        renderTaskBoard();
        refreshUpdateCardUi();

        renderAccounts();
    }

    private void syncThemeCookie(long accountId) {
        try {
            CookieManager cm;
            if (safeMode) {
                cm = CookieManager.getInstance();
            } else {
                if (profileStore == null) return;
                Profile p = profileStore.getProfile(profileName(accountId));
                if (p == null) return;
                cm = p.getCookieManager();
            }
            String existing = cm.getCookie(START_URL);
            cm.setCookie(START_URL, ThemeCookieHelper.buildClearHostThemeCookieHeader());
            cm.setCookie(START_URL, ThemeCookieHelper.buildThemeCookieHeader(existing, darkTheme));
            cm.flush();
        } catch (Exception ignored) {
        }
    }

    private void syncThemeToAllWebViews() {
        Configuration cfg = nightModeConfiguration();
        int chatBg = ContextCompat.getColor(themedContext(), R.color.chat_bg);
        String js = ThemeCookieHelper.buildDomThemeSyncScript(darkTheme);
        // 仅同步当前存活 WebView 的 Cookie 与 DOM（休眠账号打开时会自动同步主题 Cookie，免主线程全量刷盘）
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            syncThemeCookie(entry.getKey());
            WebView wv = entry.getValue();
            if (wv == null) continue;
            wv.setBackgroundColor(chatBg);
            try {
                wv.dispatchConfigurationChanged(cfg);
            } catch (Exception ignored) {
            }
            String url = wv.getUrl();
            if (url == null || MuseUrlHelper.isMusePage(url)) {
                wv.evaluateJavascript(js, null);
            }
        }
    }

    // ---------- 外部页面悬浮返回 Muse 按钮 ----------

    private void setupBackToMuseButton() {
        if (btnBackToMuse == null) return;
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        btnBackToMuse.setOnClickListener(v -> returnToMuse());
        btnBackToMuse.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    fabDownRawX = event.getRawX();
                    fabDownRawY = event.getRawY();
                    fabStartTransX = v.getTranslationX();
                    fabStartTransY = v.getTranslationY();
                    fabDragging = false;
                    v.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - fabDownRawX;
                    float dy = event.getRawY() - fabDownRawY;
                    if (!fabDragging && Math.hypot(dx, dy) > touchSlop) {
                        fabDragging = true;
                        v.setPressed(false);
                    }
                    if (fabDragging && mainContentArea != null) {
                        float nextX = fabStartTransX + dx;
                        float nextY = fabStartTransY + dy;
                        int margin = dp(8);
                        float minTransX = -(v.getLeft() - margin);
                        float maxTransX = (mainContentArea.getWidth() - v.getRight()) - margin;
                        float minTransY = -(v.getTop() - margin);
                        float maxTransY = (mainContentArea.getHeight() - v.getBottom()) - margin;
                        if (minTransX > maxTransX) {
                            float tmp = minTransX;
                            minTransX = maxTransX;
                            maxTransX = tmp;
                        }
                        if (minTransY > maxTransY) {
                            float tmp = minTransY;
                            minTransY = maxTransY;
                            maxTransY = tmp;
                        }
                        v.setTranslationX(Math.max(minTransX, Math.min(maxTransX, nextX)));
                        v.setTranslationY(Math.max(minTransY, Math.min(maxTransY, nextY)));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    v.setPressed(false);
                    if (!fabDragging) {
                        v.performClick();
                    }
                    fabDragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    fabDragging = false;
                    return true;
                default:
                    return false;
            }
        });
    }

    private void updateBackToMuseButton() {
        if (btnBackToMuse == null) return;
        String url = currentWebView != null ? currentWebView.getUrl() : null;
        boolean show = currentWebView != null
                && !store.all().isEmpty()
                && MuseUrlHelper.isExternalPage(url);
        btnBackToMuse.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void returnToMuse() {
        if (currentWebView == null) return;
        long curId = store.getCurrentId();
        if (curId >= 0) webErrored.put((int) curId, false);
        hideErrorOverlay();

        WebBackForwardList list = currentWebView.copyBackForwardList();
        int step = 0;
        if (list != null && list.getSize() > 0) {
            List<String> urls = new ArrayList<>(list.getSize());
            for (int i = 0; i < list.getSize(); i++) {
                WebHistoryItem item = list.getItemAtIndex(i);
                urls.add(item != null ? item.getUrl() : null);
            }
            step = MuseUrlHelper.findLastMuseHistoryStep(urls, list.getCurrentIndex());
        }
        if (step < 0 && currentWebView.canGoBackOrForward(step)) {
            currentWebView.goBackOrForward(step);
        } else {
            currentWebView.loadUrl(START_URL);
        }
        btnBackToMuse.setVisibility(View.GONE);
    }

    // ---------- 全屏模式 ----------

    private void enterFullscreen() {
        if (fullscreen) return;
        fullscreen = true;
        store.setFullscreen(true);
        drawerPeek = false;
        rail.setVisibility(View.GONE);
        edgeSwipe.setVisibility(View.VISIBLE);
        // 锁定抽屉，避免左缘手势先被抽屉拦截
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        drawerLayout.closeDrawer(drawerContent);
        updateCollapseButton();
    }

    private void exitFullscreen() {
        if (!fullscreen) return;
        fullscreen = false;
        store.setFullscreen(false);
        drawerPeek = false;
        rail.setVisibility(View.VISIBLE);
        edgeSwipe.setVisibility(View.GONE);
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED);
        drawerLayout.closeDrawer(drawerContent);
        updateCollapseButton();
    }

    /**
     * 沉浸态下左缘划出/轻点：临时浮现抽屉（浮在网页之上，不改变持久化的隐藏状态）。
     * 选号、点遮罩或按返回关掉抽屉后，由 DrawerListener 重新锁定，侧栏自动再隐藏；
     * 想常驻显示时，点浮现抽屉头部的「>」（即 btnCollapse，此时语义为固定侧栏）。
     */
    /**
     * 把左缘条截获的手势事件按屏幕坐标偏移转交给当前 WebView。
     * 左缘条与 WebView 在根布局中的位置不同，转发前按两者屏幕坐标差校正，
     * 让 WebView 收到的事件流与手指直接落在页面上无异（按下时间戳由 obtain 保留）。
     */
    private void forwardEdgeEventToWebView(MotionEvent src) {
        WebView wv = currentWebView;
        if (wv == null || edgeSwipe == null) return;
        MotionEvent copy = MotionEvent.obtain(src);
        int[] stripLoc = new int[2];
        int[] wvLoc = new int[2];
        edgeSwipe.getLocationOnScreen(stripLoc);
        wv.getLocationOnScreen(wvLoc);
        copy.offsetLocation(stripLoc[0] - wvLoc[0], stripLoc[1] - wvLoc[1]);
        wv.dispatchTouchEvent(copy);
        copy.recycle();
    }

    private void peekSidebar() {
        if (!fullscreen || drawerPeek) return;
        drawerPeek = true;
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED);
        drawerLayout.openDrawer(drawerContent);
        updateCollapseButton();
    }

    /** 抽屉头部按钮双语义：常驻态「<」隐藏侧栏；临时浮现态「>」固定侧栏 */
    private void updateCollapseButton() {
        if (btnCollapse == null) return;
        boolean pin = fullscreen && drawerPeek;
        btnCollapse.setImageResource(pin ? R.drawable.ic_chevron_right : R.drawable.ic_chevron_left);
        btnCollapse.setContentDescription(getString(
                pin ? R.string.cd_pin_sidebar : R.string.cd_hide_sidebar));
    }

    // ---------- WebView（每账号独立实例） ----------

    /**
     * muse.ai 页面 WebView 的统一设置：主 WebView 与额度探针的临时隐藏 WebView 共用，
     * 保证两边 UA / 视口 / 存储口径完全一致（探针页面的 DOM 结构须与用户看到的一致）。
     */
    private static void applyMuseWebSettings(WebView wv) {
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        // 与浏览器口径对齐：宽视口/概览缩放会让布局视口宽度与初始缩放偏离设备宽度，
        // muse.ai 弹层（头像资料面板等）内部滚动容器按布局视口算高会错位导致滑不动，故关闭。
        s.setUseWideViewPort(false);
        s.setLoadWithOverviewMode(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        // 支持 window.open / target="_blank"（空间与外链打开依赖）
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        // 允许语音通话与空间媒体直接播放，不被自动播放策略拦截
        s.setMediaPlaybackRequiresUserGesture(false);
        // muse.ai 原生支持日夜主题，禁用算法强行反色避免画面发灰/失真
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, false);
        }
        // 去掉 WebView 标识（; wv / Version/4.0），否则 muse.ai 会把页面重定向到 Play 商店
        String ua = s.getUserAgentString();
        if (ua != null) {
            String chromeUa = ua.replace("; wv", "");
            chromeUa = chromeUa.replaceAll("\\s*Version/[\\d.]+", "");
            s.setUserAgentString(chromeUa);
        }
    }

    private WebView getOrCreateWebView(final Account a) {
        WebView wv = webViews.get(a.id);
        if (wv != null) return wv;

        wv = new WebView(this);
        wv.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wv.setBackgroundColor(ContextCompat.getColor(themedContext(), R.color.chat_bg));

        applyMuseWebSettings(wv);

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (webErrored.get((int) a.id, false)) {
                    // 新一次加载开始：清错误标记，失败会由 onReceivedError 重新置位
                    webErrored.put((int) a.id, false);
                }
                if (a.id == store.getCurrentId()) {
                    updateBackToMuseButton();
                }
                if (BuildConfig.DIAG) maybeInjectWideViewportRewrite(view);
                // 环境伪装探针回退通道：不支持 DocumentStartScript 时在此尽早注入伪装脚本
                if (BuildConfig.DIAG) maybeInjectEnvSpoofFallback(view);
                // 全伪装探针回退通道：同上，注入的是组合脚本（EnvSpoof 三项 + userAgentData）
                if (BuildConfig.DIAG) maybeInjectFullSpoofFallback(view);
                // 旁聊宽布局：新加载开始即校正（debug29 起 want 只认面板模式，含 URL 退出判定）
                updateWideLayout(view, a.id, url);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                // 旁聊宽布局：SPA 内跳转（pushState）在此校正（面板模式的 URL 退出也走这里）
                updateWideLayout(view, a.id, url);
                if (a.id == store.getCurrentId()) {
                    updateBackToMuseButton();
                    refreshThreadStatusCard();
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                markStartupSucceeded();
                webLoaded.put((int) a.id, true);
                // 旁聊宽布局：加载完成兜底校正（重载/前进后退）
                updateWideLayout(view, a.id, url);
                Long st = loadStartAt.get((int) a.id);
                if (st != null) {
                    Log.i("MusePerf", "load end id=" + a.id + " cost="
                            + (SystemClock.uptimeMillis() - st) + "ms errored="
                            + webErrored.get((int) a.id, false));
                    loadStartAt.remove((int) a.id);
                }
                if (MuseUrlHelper.isMusePage(url)) {
                    view.evaluateJavascript(ThemeCookieHelper.buildDomThemeSyncScript(darkTheme), null);
                    if (autoApproveLevel > AutoApproveHelper.LEVEL_OFF) {
                        view.evaluateJavascript(AutoApproveHelper.buildSyncScript(autoApproveLevel), null);
                    }
                    if (isProbeEnabled()) {
                        view.evaluateJavascript(TaskProbeHelper.buildStartScript(), null);
                    }
                    // v1.5.20 悬浮状态卡：只读采集原装卡数据 + 旁聊活动观察（脚本自检页面类型）
                    view.evaluateJavascript(CharmHarvestHelper.buildStartScript(), null);
                    view.evaluateJavascript(ThreadActivityProbe.buildStartScript(), null);
                    if (a.hasBackground) {
                        view.evaluateJavascript(BackgroundHelper.buildApplyScript(), null);
                    }
                    view.evaluateJavascript(PanelScrollRescue.buildRescueScript(), null);
                }
                view.evaluateJavascript(MediaDownloadHelper.buildRevokeObjectUrlGuardScript(), null);
                view.evaluateJavascript(MediaDownloadHelper.buildBlobNameCaptureScript(), null);
                if (BuildConfig.DIAG) maybeRunDesktopModeProbeScan(view);
                // 宽视口探针：加载完成再补注一次改写（防页面在加载中重置 meta），并挂自动扫描
                if (BuildConfig.DIAG) maybeInjectWideViewportRewrite(view);
                if (BuildConfig.DIAG) maybeRunWideViewportProbeScan(view);
                if (BuildConfig.DIAG) maybeRunEnvSpoofProbeScan(view);
                if (BuildConfig.DIAG) maybeRunFullSpoofProbeScan(view);
                if (a.id != store.getCurrentId()) return;
                if (webErrored.get((int) a.id, false)) {
                    showErrorOverlay(null); // 错误页已渲染，保持遮罩等用户重试
                } else {
                    hideErrorOverlay();
                }
                updateBackToMuseButton();
                refreshThreadStatusCard();
                long elapsed = SystemClock.uptimeMillis() - splashShownAt;
                webContainer.postDelayed(hideSplashRunnable,
                        Math.max(0, MIN_SPLASH_MS - elapsed));
                if (MuseUrlHelper.isMusePage(url)) {
                    refreshLogged(false);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (!request.isForMainFrame()) return;
                webErrored.put((int) a.id, true);
                Log.i("MusePerf", "load error id=" + a.id
                        + " desc=" + error.getDescription());
                if (a.id == store.getCurrentId()) {
                    showErrorOverlay(error.getDescription() != null
                            ? error.getDescription().toString() : null);
                    updateBackToMuseButton();
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // M2: 渲染进程崩溃时销毁并重建该账号的 WebView，返回 true 拦截，避免拖垮整个应用。
                // 账号的 Profile 数据不受影响，重建后仍是同一隔离环境（登录态保留）。
                Long crashedId = null;
                for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
                    if (en.getValue() == view) {
                        crashedId = en.getKey();
                        break;
                    }
                }
                webViews.remove(crashedId != null ? crashedId : -1L);
                if (crashedId != null) webLoaded.remove(crashedId.intValue());
                destroyWebView(view);

                boolean wasCurrent = crashedId != null
                        && crashedId.longValue() == store.getCurrentId();
                if (wasCurrent) {
                    currentWebView = null;
                    Account ca = store.findById(crashedId);
                    WebView nv = ca != null ? getOrCreateWebView(ca) : null;
                    if (nv != null) {
                        nv.setVisibility(View.VISIBLE);
                        currentWebView = nv;
                    }
                    updateBackToMuseButton();
                }
                if (crashedId != null) {
                    Log.i("MuseWebview", "renderer gone, id=" + crashedId + " rebuilt=" + wasCurrent);
                    toast(getString(R.string.toast_webview_recovered));
                }
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request != null ? request.getUrl() : null;
                if (u == null) return false;
                // 放行 http/https 以及 about/blob/data/javascript（空间 iframe 与前端路由依赖）
                if (MuseUrlHelper.isWebViewInternalScheme(u.getScheme())) return false;
                if (!request.isForMainFrame()) return true;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                return handleShowFileChooser(callback, params);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message resultMsg) {
                return handleCreateWindow(view, a.id, resultMsg);
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> handleWebPermissionRequest(request));
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                runOnUiThread(() -> {
                    if (pendingPermissionRequest == request) {
                        pendingPermissionRequest = null;
                        pendingPermissionResources = null;
                    }
                });
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (a.id == store.getCurrentId()) {
                    updatePageLoadProgress(newProgress);
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                enterCustomFullscreenVideo(view, callback);
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreenVideo();
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                if (BuildConfig.DEBUG && consoleMessage != null) {
                    Log.d("MuseConsole", consoleMessage.messageLevel() + ": "
                            + consoleMessage.message() + " (" + consoleMessage.sourceId()
                            + ":" + consoleMessage.lineNumber() + ")");
                }
                return super.onConsoleMessage(consoleMessage);
            }
        });

        wv.addJavascriptInterface(new MuseDownloadBridge(), "MuseDownload");
        wv.addJavascriptInterface(new MuseTaskBridge(a.id), "MuseTask");
        wv.addJavascriptInterface(new MuseCharmBridge(a.id), "MuseCharm");
        final WebView downloadWebView = wv;
        wv.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) ->
                handleWebDownload(downloadWebView, a.id, url, userAgent, contentDisposition, mimeType));
        wv.setOnLongClickListener(v -> handleWebLongClick(downloadWebView, a.id));

        // Profile 必须在任何页面加载前设置，且每个 WebView 只能设置一次。
        // 安全模式（系统内核 114、无 MULTI_PROFILE）跳过：用默认 Profile 单账号跑。
        if (!safeMode) {
            try {
                WebViewCompat.setProfile(wv, profileName(a.id));
            } catch (Exception e) {
                wv.destroy();
                toast(getString(R.string.toast_profile_create_failed, e.getMessage()));
                return null;
            }
        }

        // 允许第三方 Cookie（muse.ai 空间 iframe 托管在 *.metaaiusercontent.com，默认禁用三方 Cookie 会导致空间打不开）
        // 安全模式没有账号 Profile，用默认 CookieManager。
        try {
            CookieManager cm;
            if (safeMode || profileStore == null) {
                cm = CookieManager.getInstance();
            } else {
                Profile p = profileStore.getProfile(profileName(a.id));
                cm = p != null ? p.getCookieManager() : null;
            }
            if (cm != null) {
                cm.setAcceptCookie(true);
                cm.setAcceptThirdPartyCookies(wv, true);
            }
        } catch (Exception ignored) {
        }
        syncThemeCookie(a.id);

        loadStartAt.put((int) a.id, SystemClock.uptimeMillis());
        Log.i("MusePerf", "load start id=" + a.id);
        wv.loadUrl(START_URL);
        webContainer.addView(wv);
        webViews.put(a.id, wv);
        return wv;
    }

    /**
     * 捕获 window.open / target="_blank"（空间与外链打开）：
     * 使用绑定同一账号 Profile 的临时桥接 WebView 获取目标 URL 后在当前 WebView 打开，
     * 既不丢隔离态，也不会让 window.open 静默失效。
     */
    private boolean handleCreateWindow(final WebView parentView, long accountId, Message resultMsg) {
        if (resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
            return false;
        }
        final WebView child = new WebView(this);
        WebSettings cs = child.getSettings();
        cs.setJavaScriptEnabled(true);
        // 安全模式没有账号 Profile：跳过绑定，子窗口用默认 Profile。
        if (!safeMode) {
            try {
                WebViewCompat.setProfile(child, profileName(accountId));
            } catch (Exception e) {
                child.destroy();
                return false;
            }
        }
        transientPopups.add(child);
        final boolean[] routed = {false};
        final Runnable cleanup = () -> destroyTransientPopup(child);
        mainHandler.postDelayed(cleanup, POPUP_BRIDGE_TIMEOUT_MS);

        final java.util.function.Consumer<Uri> routeTarget = uri -> {
            if (routed[0] || uri == null) return;
            String scheme = uri.getScheme();
            String urlStr = uri.toString();
            if ("about".equalsIgnoreCase(scheme) || urlStr.isEmpty()) return;
            routed[0] = true;
            mainHandler.removeCallbacks(cleanup);
            child.stopLoading();
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                parentView.loadUrl(urlStr);
            } else if (!MuseUrlHelper.isWebViewInternalScheme(scheme)) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {
                }
            }
            mainHandler.post(cleanup);
        };

        child.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request != null ? request.getUrl() : null;
                if (u != null) {
                    routeTarget.accept(u);
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null && !url.isEmpty() && !"about:blank".equals(url)) {
                    routeTarget.accept(Uri.parse(url));
                }
            }
        });

        ((WebView.WebViewTransport) resultMsg.obj).setWebView(child);
        resultMsg.sendToTarget();
        return true;
    }

    private void destroyTransientPopup(WebView popup) {
        if (popup == null) return;
        if (transientPopups.remove(popup)) {
            try {
                popup.stopLoading();
                popup.destroy();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------- 附件上传（修复 + 号上传失败） ----------

    private boolean handleShowFileChooser(ValueCallback<Uri[]> callback,
                                          WebChromeClient.FileChooserParams params) {
        if (fileCallback != null) {
            fileCallback.onReceiveValue(null);
            fileCallback = null;
        }
        clearPendingCameraCapture();
        fileCallback = callback;

        Uri cameraUri = null;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            cameraUri = createCameraOutputUri();
        }
        Intent intent = FileChooserHelper.buildPickerIntent(
                params, cameraUri, getString(R.string.chooser_pick_file));
        try {
            startActivityForResult(intent, REQ_FILE);
            return true;
        } catch (Exception primaryErr) {
            clearPendingCameraCapture();
            try {
                startActivityForResult(FileChooserHelper.buildFallbackDocumentIntent(params), REQ_FILE);
                return true;
            } catch (Exception fallbackErr) {
                fileCallback = null;
                toast(getString(R.string.toast_no_filechooser));
                return false;
            }
        }
    }

    private Uri createCameraOutputUri() {
        try {
            File dir = new File(getCacheDir(), "captures");
            if (!dir.exists() && !dir.mkdirs()) return null;
            File file = File.createTempFile("muse_upload_", ".jpg", dir);
            pendingCameraFile = file;
            pendingCameraUri = FileProvider.getUriForFile(
                    this, BuildConfig.APPLICATION_ID + ".fileprovider", file);
            return pendingCameraUri;
        } catch (IOException | IllegalArgumentException e) {
            clearPendingCameraCapture();
            return null;
        }
    }

    private void clearPendingCameraCapture() {
        if (pendingCameraFile != null && pendingCameraFile.exists() && pendingCameraFile.length() == 0) {
            //noinspection ResultOfMethodCallIgnored
            pendingCameraFile.delete();
        }
        pendingCameraFile = null;
        pendingCameraUri = null;
    }

    // ---------- 网页麦克风 / 摄像头权限（启动器有权限即可直接放行） ----------

    private void handleWebPermissionRequest(PermissionRequest request) {
        if (request == null) return;
        String[] requested = request.getResources();
        if (requested == null || requested.length == 0) {
            request.deny();
            return;
        }
        List<String> supported = new ArrayList<>();
        for (String res : requested) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                    || PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                    || PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) {
                supported.add(res);
            }
        }
        if (supported.isEmpty()) {
            request.deny();
            return;
        }
        final String[] grantCandidates = supported.toArray(new String[0]);
        String origin = request.getOrigin() != null ? request.getOrigin().toString() : null;

        if (MuseUrlHelper.isTrustedWebPermissionOrigin(origin)) {
            grantOrRequestAndroidPermissions(request, grantCandidates);
            return;
        }

        // 非 Muse 的第三方网页需要用户确认一次
        boolean wantsAudio = supported.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE);
        boolean wantsVideo = supported.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
        if (!wantsAudio && !wantsVideo) {
            request.grant(grantCandidates);
            return;
        }
        int msgRes = wantsAudio && wantsVideo ? R.string.perm_dialog_msg_both
                : wantsAudio ? R.string.perm_dialog_msg_mic : R.string.perm_dialog_msg_cam;
        new AlertDialog.Builder(this)
                .setTitle(R.string.perm_dialog_title)
                .setMessage(getString(msgRes, MuseUrlHelper.displayHost(origin)))
                .setPositiveButton(R.string.btn_allow,
                        (d, w) -> grantOrRequestAndroidPermissions(request, grantCandidates))
                .setNegativeButton(R.string.btn_deny, (d, w) -> request.deny())
                .setOnCancelListener(d -> request.deny())
                .show();
    }

    private void grantOrRequestAndroidPermissions(PermissionRequest request, String[] resources) {
        List<String> missingAndroidPerms = new ArrayList<>();
        for (String res : resources) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                missingAndroidPerms.add(Manifest.permission.RECORD_AUDIO);
            } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                missingAndroidPerms.add(Manifest.permission.CAMERA);
            }
        }
        if (missingAndroidPerms.isEmpty()) {
            try {
                request.grant(resources);
            } catch (Exception ignored) {
            }
            return;
        }
        if (pendingPermissionRequest != null) {
            try {
                pendingPermissionRequest.deny();
            } catch (Exception ignored) {
            }
        }
        pendingPermissionRequest = request;
        pendingPermissionResources = resources;
        ActivityCompat.requestPermissions(this,
                missingAndroidPerms.toArray(new String[0]), REQ_WEB_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        if (requestCode == REQ_WEB_PERMISSION && pendingPermissionRequest != null) {
            PermissionRequest req = pendingPermissionRequest;
            String[] candidates = pendingPermissionResources;
            pendingPermissionRequest = null;
            pendingPermissionResources = null;

            List<String> granted = new ArrayList<>();
            boolean wantedAudio = false;
            if (candidates != null) {
                for (String res : candidates) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                        wantedAudio = true;
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED) {
                            granted.add(res);
                        }
                    } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                                == PackageManager.PERMISSION_GRANTED) {
                            granted.add(res);
                        }
                    } else {
                        granted.add(res);
                    }
                }
            }
            try {
                if (!granted.isEmpty()) {
                    req.grant(granted.toArray(new String[0]));
                } else {
                    req.deny();
                    toast(getString(wantedAudio ? R.string.toast_mic_denied : R.string.toast_perm_denied));
                }
            } catch (Exception ignored) {
            }
            return;
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    private void showErrorOverlay(String msg) {
        if (msg != null && !msg.isEmpty()) {
            errorMsg.setText(msg);
        } else {
            errorMsg.setText(R.string.error_generic);
        }
        errorOverlay.setVisibility(View.VISIBLE);
    }

    private void hideErrorOverlay() {
        errorOverlay.setVisibility(View.GONE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE && fileCallback != null) {
            boolean cameraReady = pendingCameraFile != null
                    && pendingCameraFile.exists()
                    && pendingCameraFile.length() > 0;
            Uri[] results = FileChooserHelper.extractUris(
                    resultCode, data, pendingCameraUri, cameraReady);
            if (!cameraReady) clearPendingCameraCapture();
            else {
                pendingCameraFile = null;
                pendingCameraUri = null;
            }
            ValueCallback<Uri[]> cb = fileCallback;
            fileCallback = null;
            cb.onReceiveValue(results);
            return;
        }
        if (requestCode == REQ_CONFIG && resultCode == RESULT_OK && store != null) {
            store.reload();
            resolveCurrentAccountProxy();
            // 头像图片可能已更新，失效该账号的内存缓存再重渲染
            long changedId = data != null ? data.getLongExtra("account_id", -1) : -1;
            if (changedId >= 0) {
                AvatarStore.evict(changedId);
                BackgroundStore.evict(changedId);
            }
            renderAccounts();
            refreshBackgroundLayer();
            NasSync.requestDelayed(syncHost);
            // CK 导入成功回流：自动切到该账号（switchTo 会应用它自己的代理并关抽屉）
            // 并刷新页面，让刚写入的登录态立刻生效、肉眼可见
            boolean cookieImported = data != null
                    && data.getBooleanExtra("cookie_imported", false);
            if (cookieImported && changedId >= 0 && store.findById(changedId) != null
                    && switchTo(changedId, true)) {
                WebView wv = webViews.get(changedId);
                if (wv != null) wv.reload();
                refreshLogged(true);
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onStart() {
        super.onStart();
        inBackground = false;
        cancelDelayedEviction();
        resumeWebViewTimersIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (store == null || drawerLayout == null) return;
        inBackground = false;
        cancelDelayedEviction();
        resumeWebViewTimersIfNeeded();
        if (currentWebView != null) currentWebView.onResume();
        // 元数据刷新不能依赖 Cookie 状态发生变化。
        store.reload();
        checkStoreNotice();
        renderAccounts();
        refreshLogged(false);
        resolveCurrentAccountProxy();
        startPendingPolling();
        if (BuildConfig.DIAG) maybeRunScrollProbeDiag();
    }

    /**
     * 诊断版专用：消费 DiagActivity 排队的页面滚动探针。正式版
     * BuildConfig.DIAG=false，永不触发。
     */
    private void maybeRunScrollProbeDiag() {
        if (!ScrollProbe.consume()) return;
        executeScrollProbeDiag();
    }

    /**
     * 诊断版专用：对当前账号 WebView 执行 ScrollProbe.SCRIPT，把面板滚动容器的
     * 几何/计算样式/程序滚动结果逐行写进 DiagLog（标签 ScrollProbe）。
     * 两个入口共用：DiagActivity 排队（onResume 消费）与 WebView 上方的浮动按钮
     * （面板开着时直达，不经 Activity 切换，弹层不会被点外关闭）。
     */
    private void executeScrollProbeDiag() {
        WebView wv = currentWebView;
        if (wv == null) {
            DiagLog.log("ScrollProbe", "无当前 WebView，探针未执行");
            return;
        }
        DiagLog.log("ScrollProbe", "开始抓取当前页面滚动信息");
        try {
            wv.evaluateJavascript(ScrollProbe.SCRIPT, raw -> {
                String text = ScrollProbe.decodeJsStringResult(raw);
                if (text == null || text.isEmpty()) {
                    DiagLog.log("ScrollProbe", "探针无结果");
                    return;
                }
                for (String line : ScrollProbe.splitForLog(text)) {
                    DiagLog.log("ScrollProbe", line);
                }
                DiagLog.log("ScrollProbe", "抓取完成，去诊断页看日志");
            });
        } catch (Exception e) {
            DiagLog.log("ScrollProbe", "探针执行异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 诊断版专用：在 WebView 区域右下方放一个半透明浮动按钮「抓滚动」。
     * 排队抓法有个死穴——用户开好面板后要去点抽屉/设置进诊断页，muse.ai 的弹层
     * 会先被点外关闭，回主界面时探针只能抓到聊天页。原生按钮的点击不经过页面，
     * 面板保持打开，点它即直接对当前 WebView 执行探针。仅 DIAG 创建，
     * 正式版零变化（连视图都不建）。
     */
    private void setupDiagScrollProbeButton() {
        if (!(mainContentArea instanceof FrameLayout)) return;
        TextView btn = new TextView(this);
        btn.setText("抓滚动");
        btn.setTextSize(12);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB3000000);
        bg.setCornerRadius(dp(16));
        btn.setBackground(bg);
        btn.setPadding(dp(12), dp(7), dp(12), dp(7));
        btn.setAlpha(0.85f);
        btn.setElevation(dp(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = dp(16);
        // 避开右下角「回 Muse」悬浮按钮（底距 24dp、高 40dp）与页面底部输入框
        lp.bottomMargin = dp(80);
        ((FrameLayout) mainContentArea).addView(btn, lp);
        diagScrollProbeButton = btn;
        btn.setOnClickListener(v -> executeScrollProbeDiag());
    }

    /**
     * 诊断版专用：对当前账号 WebView 执行 StatusCardProbe.SCRIPT，把状态卡候选
     * 的几何/计算样式与遮挡检查结果逐行写进 DiagLog（标签 StatusCard）。
     * 结果回传走与 ScrollProbe 相同的 evaluateJavascript 返回值通道（解码/分行
     * 复用 ScrollProbe 的工具方法），不另开桥。
     */
    private void executeStatusCardProbeDiag() {
        WebView wv = currentWebView;
        if (wv == null) {
            DiagLog.log("StatusCard", "无当前 WebView，探针未执行");
            return;
        }
        executeStatusCardProbeOn(wv);
    }

    /** 对指定 WebView 执行状态卡扫描（浮动按钮与桌面模式探针共用）。 */
    private void executeStatusCardProbeOn(WebView wv) {
        DiagLog.log("StatusCard", "开始抓取当前页面状态卡信息");
        try {
            wv.evaluateJavascript(StatusCardProbe.SCRIPT, raw -> {
                String text = ScrollProbe.decodeJsStringResult(raw);
                if (text == null || text.isEmpty()) {
                    DiagLog.log("StatusCard", "探针无结果");
                    return;
                }
                for (String line : ScrollProbe.splitForLog(text)) {
                    DiagLog.log("StatusCard", line);
                }
                DiagLog.log("StatusCard", "抓取完成，去诊断页看日志");
            });
        } catch (Exception e) {
            DiagLog.log("StatusCard", "探针执行异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 诊断版专用：在 WebView 区域右下方放第二个浮动按钮「抓状态卡」，与
     * 「抓滚动」同列、位于其上方（底距 128dp，避开抓滚动的 80dp 与底部
     * 输入框），样式与抓滚动一致。仅 DIAG 创建，正式版零变化。
     */
    private void setupDiagStatusCardButton() {
        if (!(mainContentArea instanceof FrameLayout)) return;
        TextView btn = new TextView(this);
        btn.setText("抓状态卡");
        btn.setTextSize(12);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB3000000);
        bg.setCornerRadius(dp(16));
        btn.setBackground(bg);
        btn.setPadding(dp(12), dp(7), dp(12), dp(7));
        btn.setAlpha(0.85f);
        btn.setElevation(dp(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = dp(16);
        // 与「抓滚动」（底距 80dp）同列上移一档：按钮高约 36dp + 12dp 间隔
        lp.bottomMargin = dp(128);
        ((FrameLayout) mainContentArea).addView(btn, lp);
        diagStatusCardButton = btn;
        btn.setOnClickListener(v -> executeStatusCardProbeDiag());
    }

    /**
     * 诊断版专用：第三个浮动按钮「测桌面渲染」，与「抓滚动」（底距 80dp）、
     * 「抓状态卡」（底距 128dp）同列再上移一档（底距 176dp），样式一致。
     * 开关式：点一次开启桌面模式探针，再点一次关闭并恢复。仅 DIAG 创建。
     */
    private void setupDiagDesktopModeButton() {
        if (!(mainContentArea instanceof FrameLayout)) return;
        TextView btn = new TextView(this);
        btn.setText(DesktopModeProbe.BUTTON_TEXT);
        btn.setTextSize(12);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(12), dp(7), dp(12), dp(7));
        btn.setAlpha(0.85f);
        btn.setElevation(dp(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = dp(16);
        // 与「抓状态卡」（底距 128dp）同列再上移一档：按钮高约 36dp + 12dp 间隔
        lp.bottomMargin = dp(176);
        ((FrameLayout) mainContentArea).addView(btn, lp);
        diagDesktopModeButton = btn;
        refreshDesktopModeButtonState();
        btn.setOnClickListener(v -> toggleDesktopModeProbe());
    }

    /** 桌面模式探针按钮的开关态外观：开启时底色变蓝，关闭时与其它探针按钮同款黑。 */
    private void refreshDesktopModeButtonState() {
        if (diagDesktopModeButton == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(desktopProbeOn ? 0xB31565C0 : 0xB3000000);
        bg.setCornerRadius(dp(16));
        diagDesktopModeButton.setBackground(bg);
    }

    /**
     * 桌面模式探针开关。开启：保存当前账号 WebView 的现行设置（UA / 宽视口 /
     * 概览模式），换上桌面 UA + 宽视口 + 概览模式后重载当前页；重载完成由
     * onPageFinished 挂点触发延时自动扫描（见 maybeRunDesktopModeProbeScan）。
     * 关闭：把保存的原设置写回同一个 WebView 并重载，见 stopDesktopModeProbe。
     * 设置只作用于被武装的这一个 WebView，不动 applyMuseWebSettings 的默认
     * 口径，其它账号新建的 WebView 不受影响；状态不持久化，重启即清零。
     */
    private void toggleDesktopModeProbe() {
        if (desktopProbeOn) {
            stopDesktopModeProbe();
            return;
        }
        // 与宽视口探针互斥：开本探针前先关掉它（它会自己重载恢复页面视口）
        if (wideViewportProbeOn) stopWideViewportProbe();
        // 与环境伪装探针互斥：开本探针前先关掉它（它会自己注销脚本并重载）
        if (envSpoofProbeOn) stopEnvSpoofProbe();
        // 与全伪装探针互斥：开本探针前先关掉它（它会自己注销脚本、恢复设置并重载）
        if (fullSpoofProbeOn) stopFullSpoofProbe();
        WebView wv = currentWebView;
        if (wv == null) {
            DiagLog.log("StatusCard", "无当前 WebView，桌面模式探针未开启");
            return;
        }
        try {
            WebSettings s = wv.getSettings();
            desktopProbeSavedUa = s.getUserAgentString();
            desktopProbeSavedWideViewPort = s.getUseWideViewPort();
            desktopProbeSavedOverviewMode = s.getLoadWithOverviewMode();
            s.setUserAgentString(DesktopModeProbe.DESKTOP_UA);
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
            desktopProbeWebView = wv;
            desktopProbeOn = true;
            desktopProbeScanArmed = true;
            refreshDesktopModeButtonState();
            DiagLog.log("StatusCard", "桌面模式探针 已开启（桌面 UA + 宽视口），重载页面，渲染后自动扫描");
            wv.reload();
        } catch (Exception e) {
            desktopProbeOn = false;
            desktopProbeScanArmed = false;
            desktopProbeWebView = null;
            refreshDesktopModeButtonState();
            DiagLog.log("StatusCard", "桌面模式探针开启异常: " + e.getClass().getSimpleName());
        }
    }

    /** 关闭桌面模式探针：原设置写回被武装的 WebView 并重载，状态清零。 */
    private void stopDesktopModeProbe() {
        WebView wv = desktopProbeWebView;
        desktopProbeOn = false;
        desktopProbeScanArmed = false;
        desktopProbeWebView = null;
        refreshDesktopModeButtonState();
        if (wv != null) {
            try {
                WebSettings s = wv.getSettings();
                s.setUserAgentString(desktopProbeSavedUa);
                s.setUseWideViewPort(desktopProbeSavedWideViewPort);
                s.setLoadWithOverviewMode(desktopProbeSavedOverviewMode);
                wv.reload();
            } catch (Exception ignored) {
                // WebView 可能已被 LRU 回收销毁，其设置随实例一起消失，无需恢复
            }
        }
        DiagLog.log("StatusCard", DesktopModeProbe.OFF_LINE);
    }

    /**
     * 桌面模式探针的自动扫描挂点：由各账号 WebViewClient 的 onPageFinished 调用
     * （正式版 BuildConfig.DIAG=false，永不触发）。仅当完成的是被武装的那个
     * WebView 且扫描待触发时，才延时 {@link DesktopModeProbe#SCAN_DELAY_MS}
     * 毫秒（等 React 渲染）后执行扫描。
     */
    private void maybeRunDesktopModeProbeScan(WebView view) {
        if (!desktopProbeOn || !desktopProbeScanArmed) return;
        if (view != desktopProbeWebView) return;
        desktopProbeScanArmed = false;
        final WebView target = view;
        mainHandler.postDelayed(() -> runDesktopModeProbeScan(target),
                DesktopModeProbe.SCAN_DELAY_MS);
    }

    /**
     * 延时到点后真正扫描：先回读页面所见 UA 与 innerWidth 打模式行，再对同一个
     * WebView 执行状态卡扫描（结果同写 StatusCard 标签，紧跟在模式行之后）。
     * 延时期间探针被关闭或目标已换则放弃。
     */
    private void runDesktopModeProbeScan(WebView wv) {
        if (!desktopProbeOn || wv != desktopProbeWebView) return;
        try {
            wv.evaluateJavascript(DesktopModeProbe.MODE_SCRIPT, raw -> {
                if (!desktopProbeOn || wv != desktopProbeWebView) return;
                String text = ScrollProbe.decodeJsStringResult(raw);
                DiagLog.log("StatusCard", DesktopModeProbe.formatModeLine(text));
                executeStatusCardProbeOn(wv);
            });
        } catch (Exception e) {
            DiagLog.log("StatusCard", "桌面模式探针执行异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 诊断版专用：第四个浮动按钮「测宽视口」，与「抓滚动」（底距 80dp）、
     * 「抓状态卡」（128dp）、「测桌面渲染」（176dp）同列再上移一档（底距
     * 224dp），样式一致。开关式：点一次武装视口改写，再点一次解除。仅 DIAG。
     */
    private void setupDiagWideViewportButton() {
        if (!(mainContentArea instanceof FrameLayout)) return;
        TextView btn = new TextView(this);
        btn.setText(WideViewportProbe.BUTTON_TEXT);
        btn.setTextSize(12);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(12), dp(7), dp(12), dp(7));
        btn.setAlpha(0.85f);
        btn.setElevation(dp(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = dp(16);
        // 与「测桌面渲染」（底距 176dp）同列再上移一档：按钮高约 36dp + 12dp 间隔
        lp.bottomMargin = dp(224);
        ((FrameLayout) mainContentArea).addView(btn, lp);
        diagWideViewportButton = btn;
        refreshWideViewportButtonState();
        btn.setOnClickListener(v -> toggleWideViewportProbe());
    }

    /** 宽视口探针按钮的开关态外观：开启时底色变蓝，关闭时与其它探针按钮同款黑。 */
    private void refreshWideViewportButtonState() {
        if (diagWideViewportButton == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(wideViewportProbeOn ? 0xB31565C0 : 0xB3000000);
        bg.setCornerRadius(dp(16));
        diagWideViewportButton.setBackground(bg);
    }

    /**
     * 宽视口探针开关。开启：武装当前账号 WebView（后续每次导航的 onPageStarted
     * 与 onPageFinished 都由 maybeInjectWideViewportRewrite 注入改写脚本，把页面
     * viewport meta 改成 width=1024），随后重载当前页（当前 URL 由 reload 沿用，
     * 无需另存）；重载完成由 onPageFinished 挂点触发延时自动扫描。与桌面模式
     * 探针互斥：开本探针前先关掉它。关闭见 stopWideViewportProbe。
     */
    private void toggleWideViewportProbe() {
        if (wideViewportProbeOn) {
            stopWideViewportProbe();
            return;
        }
        // 与桌面模式探针互斥：开本探针前先关掉它（它会自己恢复设置并重载）
        if (desktopProbeOn) stopDesktopModeProbe();
        // 与环境伪装探针互斥：开本探针前先关掉它（它会自己注销脚本并重载）
        if (envSpoofProbeOn) stopEnvSpoofProbe();
        // 与全伪装探针互斥：开本探针前先关掉它（它会自己注销脚本、恢复设置并重载）
        if (fullSpoofProbeOn) stopFullSpoofProbe();
        WebView wv = currentWebView;
        if (wv == null) {
            DiagLog.log("StatusCard", "无当前 WebView，宽视口探针未开启");
            return;
        }
        wideViewportProbeWebView = wv;
        wideViewportProbeOn = true;
        wideViewportProbeScanArmed = true;
        refreshWideViewportButtonState();
        DiagLog.log("StatusCard", "宽视口探针 已开启（改写 viewport 为 width="
                + WideViewportProbe.TARGET_WIDTH + "），重载页面，渲染后自动扫描");
        wv.reload();
    }

    /** 关闭宽视口探针：解除武装并重载被武装的 WebView，页面回到自带 viewport。 */
    private void stopWideViewportProbe() {
        WebView wv = wideViewportProbeWebView;
        wideViewportProbeOn = false;
        wideViewportProbeScanArmed = false;
        wideViewportProbeWebView = null;
        refreshWideViewportButtonState();
        if (wv != null) {
            try {
                wv.reload();
            } catch (Exception ignored) {
                // WebView 可能已被 LRU 回收销毁，改写只存在于其文档内，随实例一起消失
            }
        }
        DiagLog.log("StatusCard", WideViewportProbe.OFF_LINE);
    }

    /**
     * 宽视口改写注入挂点：由各账号 WebViewClient 的 onPageStarted 与
     * onPageFinished 调用（正式版 BuildConfig.DIAG=false，永不触发）。仅当探针
     * 开启且是被武装的那个 WebView 时才执行改写脚本，每次注入后把改写前后
     * innerWidth 回读打一行日志（标签 StatusCard），改没改成一眼可见。
     */
    private void maybeInjectWideViewportRewrite(WebView view) {
        if (!wideViewportProbeOn || view != wideViewportProbeWebView) return;
        try {
            view.evaluateJavascript(WideViewportProbe.REWRITE_SCRIPT, raw -> {
                String text = ScrollProbe.decodeJsStringResult(raw);
                DiagLog.log("StatusCard", WideViewportProbe.formatRewriteLine(text));
            });
        } catch (Exception e) {
            DiagLog.log("StatusCard", "宽视口探针改写异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 宽视口探针的自动扫描挂点：由各账号 WebViewClient 的 onPageFinished 调用。
     * 仅当完成的是被武装的那个 WebView 且扫描待触发时，才延时
     * {@link WideViewportProbe#SCAN_DELAY_MS} 毫秒（等页面按新宽度重排并渲染）
     * 后执行扫描。
     */
    private void maybeRunWideViewportProbeScan(WebView view) {
        if (!wideViewportProbeOn || !wideViewportProbeScanArmed) return;
        if (view != wideViewportProbeWebView) return;
        wideViewportProbeScanArmed = false;
        final WebView target = view;
        mainHandler.postDelayed(() -> runWideViewportProbeScan(target),
                WideViewportProbe.SCAN_DELAY_MS);
    }

    /**
     * 延时到点后真正扫描：先回读扫描时 innerWidth 打模式行，再对同一个 WebView
     * 执行状态卡扫描（结果同写 StatusCard 标签，紧跟在模式行之后）。延时期间
     * 探针被关闭或目标已换则放弃。
     */
    private void runWideViewportProbeScan(WebView wv) {
        if (!wideViewportProbeOn || wv != wideViewportProbeWebView) return;
        try {
            wv.evaluateJavascript(WideViewportProbe.MODE_SCRIPT, raw -> {
                if (!wideViewportProbeOn || wv != wideViewportProbeWebView) return;
                String text = ScrollProbe.decodeJsStringResult(raw);
                DiagLog.log("StatusCard", WideViewportProbe.formatModeLine(text));
                executeStatusCardProbeOn(wv);
            });
        } catch (Exception e) {
            DiagLog.log("StatusCard", "宽视口探针执行异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 诊断版专用：第五个浮动按钮「测环境伪装」，与「抓滚动」（底距 80dp）、
     * 「抓状态卡」（128dp）、「测桌面渲染」（176dp）、「测宽视口」（224dp）
     * 同列再上移一档（底距 272dp），样式一致。开关式：点一次注册 document-start
     * 伪装脚本并重载，再点一次注销并恢复。仅 DIAG 创建，正式版零变化。
     */
    private void setupDiagEnvSpoofButton() {
        if (!(mainContentArea instanceof FrameLayout)) return;
        TextView btn = new TextView(this);
        btn.setText(EnvSpoofProbe.BUTTON_TEXT);
        btn.setTextSize(12);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(12), dp(7), dp(12), dp(7));
        btn.setAlpha(0.85f);
        btn.setElevation(dp(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = dp(16);
        // 与「测宽视口」（底距 224dp）同列再上移一档：按钮高约 36dp + 12dp 间隔
        lp.bottomMargin = dp(272);
        ((FrameLayout) mainContentArea).addView(btn, lp);
        diagEnvSpoofButton = btn;
        refreshEnvSpoofButtonState();
        btn.setOnClickListener(v -> toggleEnvSpoofProbe());
    }

    /** 环境伪装探针按钮的开关态外观：开启时底色变蓝，关闭时与其它探针按钮同款黑。 */
    private void refreshEnvSpoofButtonState() {
        if (diagEnvSpoofButton == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(envSpoofProbeOn ? 0xB31565C0 : 0xB3000000);
        bg.setCornerRadius(dp(16));
        diagEnvSpoofButton.setBackground(bg);
    }

    /**
     * 环境伪装探针开关。开启：先与桌面模式/宽视口探针互斥关掉它们；再对当前
     * 账号 WebView 注册 document-start 伪装脚本（优先 androidx.webkit 的
     * WebViewCompat.addDocumentStartJavaScript，只对 {@link EnvSpoofProbe#ORIGIN_RULE}
     * 生效；设备 WebView 不支持 DOCUMENT_START_SCRIPT 特性、或注册抛异常时
     * 退用 onPageStarted 尽早注入，见 maybeInjectEnvSpoofFallback），随后重载
     * 当前页；重载完成由 onPageFinished 挂点触发延时自动扫描（先回读模式行，
     * 再跑状态卡扫描）。关闭见 stopEnvSpoofProbe。状态不持久化，重启清零。
     */
    private void toggleEnvSpoofProbe() {
        if (envSpoofProbeOn) {
            stopEnvSpoofProbe();
            return;
        }
        // 与桌面模式/宽视口探针互斥：开本探针前先关掉它们（各自会恢复并重载）
        if (desktopProbeOn) stopDesktopModeProbe();
        if (wideViewportProbeOn) stopWideViewportProbe();
        // 与全伪装探针互斥：开本探针前先关掉它（它会自己注销脚本、恢复设置并重载）
        if (fullSpoofProbeOn) stopFullSpoofProbe();
        WebView wv = currentWebView;
        if (wv == null) {
            DiagLog.log("StatusCard", "无当前 WebView，环境伪装探针未开启");
            return;
        }
        envSpoofProbeWebView = wv;
        envSpoofUseDocStart = WebViewFeature.isFeatureSupported(
                WebViewFeature.DOCUMENT_START_SCRIPT);
        envSpoofScriptHandler = null;
        if (envSpoofUseDocStart) {
            try {
                envSpoofScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                        wv, EnvSpoofProbe.SPOOF_SCRIPT,
                        Collections.singleton(EnvSpoofProbe.ORIGIN_RULE));
            } catch (Exception e) {
                // 注册失败退回 onPageStarted 注入通道，探针照常可用
                envSpoofUseDocStart = false;
                envSpoofScriptHandler = null;
            }
        }
        envSpoofProbeOn = true;
        envSpoofProbeScanArmed = true;
        refreshEnvSpoofButtonState();
        DiagLog.log("StatusCard", "环境伪装探针 已开启（JS 环境伪装为桌面值，通道="
                + (envSpoofUseDocStart ? "DocumentStartScript" : "onPageStarted 注入")
                + "），重载页面，渲染后自动扫描");
        wv.reload();
    }

    /** 关闭环境伪装探针：注销 document-start 脚本（或解除武装）并重载，状态清零。 */
    private void stopEnvSpoofProbe() {
        WebView wv = envSpoofProbeWebView;
        envSpoofProbeOn = false;
        envSpoofProbeScanArmed = false;
        envSpoofProbeWebView = null;
        if (envSpoofScriptHandler != null) {
            try {
                envSpoofScriptHandler.remove();
            } catch (Exception ignored) {
                // WebView 可能已被 LRU 回收销毁，脚本注册随实例一起消失
            }
            envSpoofScriptHandler = null;
        }
        refreshEnvSpoofButtonState();
        if (wv != null) {
            try {
                wv.reload();
            } catch (Exception ignored) {
                // WebView 可能已被 LRU 回收销毁，伪装只存在于其文档内，随实例一起消失
            }
        }
        DiagLog.log("StatusCard", EnvSpoofProbe.OFF_LINE);
    }

    /**
     * 环境伪装回退注入挂点：由各账号 WebViewClient 的 onPageStarted 调用
     * （正式版 BuildConfig.DIAG=false，永不触发）。仅当探针开启、走的是回退
     * 通道（设备 WebView 不支持 DocumentStartScript）且是被武装的那个
     * WebView 时，才在此尽早把伪装脚本注进新文档；脚本本身幂等，与页面自身
     * 脚本的先后只能尽力而为——这正是回退通道不如 document-start 的地方，
     * 模式行的 spoof 回读会如实暴露伪装有没有落地。
     */
    private void maybeInjectEnvSpoofFallback(WebView view) {
        if (!envSpoofProbeOn || envSpoofUseDocStart) return;
        if (view != envSpoofProbeWebView) return;
        try {
            view.evaluateJavascript(EnvSpoofProbe.SPOOF_SCRIPT, null);
        } catch (Exception e) {
            DiagLog.log("StatusCard", "环境伪装探针注入异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 环境伪装探针的自动扫描挂点：由各账号 WebViewClient 的 onPageFinished 调用。
     * 仅当完成的是被武装的那个 WebView 且扫描待触发时，才延时
     * {@link EnvSpoofProbe#SCAN_DELAY_MS} 毫秒（等 React 渲染）后执行扫描。
     */
    private void maybeRunEnvSpoofProbeScan(WebView view) {
        if (!envSpoofProbeOn || !envSpoofProbeScanArmed) return;
        if (view != envSpoofProbeWebView) return;
        envSpoofProbeScanArmed = false;
        final WebView target = view;
        mainHandler.postDelayed(() -> runEnvSpoofProbeScan(target),
                EnvSpoofProbe.SCAN_DELAY_MS);
    }

    /**
     * 延时到点后真正扫描：先回读页面所见 innerWidth / matchMedia / maxTouchPoints
     * 与伪装成败打模式行，再对同一个 WebView 执行状态卡扫描（结果同写
     * StatusCard 标签，紧跟在模式行之后）。延时期间探针被关闭或目标已换则放弃。
     */
    private void runEnvSpoofProbeScan(WebView wv) {
        if (!envSpoofProbeOn || wv != envSpoofProbeWebView) return;
        try {
            wv.evaluateJavascript(EnvSpoofProbe.MODE_SCRIPT, raw -> {
                if (!envSpoofProbeOn || wv != envSpoofProbeWebView) return;
                String text = ScrollProbe.decodeJsStringResult(raw);
                DiagLog.log("StatusCard", EnvSpoofProbe.formatModeLine(text));
                executeStatusCardProbeOn(wv);
            });
        } catch (Exception e) {
            DiagLog.log("StatusCard", "环境伪装探针执行异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 诊断版专用：第六个浮动按钮「测全伪装」，与「抓滚动」（底距 80dp）、
     * 「抓状态卡」（128dp）、「测桌面渲染」（176dp）、「测宽视口」（224dp）、
     * 「测环境伪装」（272dp）同列再上移一档（底距 320dp），样式一致。开关式：
     * 点一次同时施加桌面设置与组合伪装脚本并重载，再点一次全部恢复。仅 DIAG
     * 创建，正式版零变化。
     */
    private void setupDiagFullSpoofButton() {
        if (!(mainContentArea instanceof FrameLayout)) return;
        TextView btn = new TextView(this);
        btn.setText(FullSpoofProbe.BUTTON_TEXT);
        btn.setTextSize(12);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(12), dp(7), dp(12), dp(7));
        btn.setAlpha(0.85f);
        btn.setElevation(dp(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = dp(16);
        // 与「测环境伪装」（底距 272dp）同列再上移一档：按钮高约 36dp + 12dp 间隔
        lp.bottomMargin = dp(320);
        ((FrameLayout) mainContentArea).addView(btn, lp);
        diagFullSpoofButton = btn;
        refreshFullSpoofButtonState();
        btn.setOnClickListener(v -> toggleFullSpoofProbe());
    }

    /** 全伪装探针按钮的开关态外观：开启时底色变蓝，关闭时与其它探针按钮同款黑。 */
    private void refreshFullSpoofButtonState() {
        if (diagFullSpoofButton == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fullSpoofProbeOn ? 0xB31565C0 : 0xB3000000);
        bg.setCornerRadius(dp(16));
        diagFullSpoofButton.setBackground(bg);
    }

    /**
     * 全伪装探针开关：桌面模式探针（宿主设置）与环境伪装探针（JS 信号）的
     * 组合版，两个单项都已测过无卡，本探针测「UA + 全部 JS 信号同时桌面化」。
     * 开启：先与其余三探针互斥关掉它们；再保存当前账号 WebView 的现行设置
     * （UA / 宽视口 / 概览模式），换上 {@link DesktopModeProbe#DESKTOP_UA} +
     * 宽视口 + 概览模式；并注册组合 document-start 脚本
     * {@link FullSpoofProbe#COMBINED_SCRIPT}（= EnvSpoof 三项伪装 +
     * userAgentData 追加，源规则沿用 {@link EnvSpoofProbe#ORIGIN_RULE}；
     * 不支持 DOCUMENT_START_SCRIPT 或注册异常时退用 onPageStarted 注入，见
     * maybeInjectFullSpoofFallback），随后重载；重载完成由 onPageFinished
     * 挂点触发延时自动扫描（先回读模式行，再跑状态卡扫描）。开启中途异常
     * 则尽力回滚（注销脚本 + 写回设置），不把 WebView 留在半伪装态。关闭见
     * stopFullSpoofProbe。状态不持久化，重启清零。
     */
    private void toggleFullSpoofProbe() {
        if (fullSpoofProbeOn) {
            stopFullSpoofProbe();
            return;
        }
        // 与其余三探针互斥：开本探针前先关掉它们（各自会恢复设置/注销脚本并重载）
        if (desktopProbeOn) stopDesktopModeProbe();
        if (wideViewportProbeOn) stopWideViewportProbe();
        if (envSpoofProbeOn) stopEnvSpoofProbe();
        WebView wv = currentWebView;
        if (wv == null) {
            DiagLog.log("StatusCard", "无当前 WebView，全伪装探针未开启");
            return;
        }
        try {
            WebSettings s = wv.getSettings();
            fullSpoofSavedUa = s.getUserAgentString();
            fullSpoofSavedWideViewPort = s.getUseWideViewPort();
            fullSpoofSavedOverviewMode = s.getLoadWithOverviewMode();
            s.setUserAgentString(DesktopModeProbe.DESKTOP_UA);
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
            fullSpoofProbeWebView = wv;
            fullSpoofUseDocStart = WebViewFeature.isFeatureSupported(
                    WebViewFeature.DOCUMENT_START_SCRIPT);
            fullSpoofScriptHandler = null;
            if (fullSpoofUseDocStart) {
                try {
                    fullSpoofScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                            wv, FullSpoofProbe.COMBINED_SCRIPT,
                            Collections.singleton(EnvSpoofProbe.ORIGIN_RULE));
                } catch (Exception e) {
                    // 注册失败退回 onPageStarted 注入通道，探针照常可用
                    fullSpoofUseDocStart = false;
                    fullSpoofScriptHandler = null;
                }
            }
            fullSpoofProbeOn = true;
            fullSpoofProbeScanArmed = true;
            refreshFullSpoofButtonState();
            DiagLog.log("StatusCard", "全伪装探针 已开启（桌面 UA + 宽视口 + JS 环境伪装"
                    + " + userAgentData，通道="
                    + (fullSpoofUseDocStart ? "DocumentStartScript" : "onPageStarted 注入")
                    + "），重载页面，渲染后自动扫描");
            wv.reload();
        } catch (Exception e) {
            // 回滚：注销已注册的脚本并写回原设置，别把 WebView 留在半伪装态
            if (fullSpoofScriptHandler != null) {
                try {
                    fullSpoofScriptHandler.remove();
                } catch (Exception ignored) {
                }
                fullSpoofScriptHandler = null;
            }
            try {
                WebSettings s = wv.getSettings();
                s.setUserAgentString(fullSpoofSavedUa);
                s.setUseWideViewPort(fullSpoofSavedWideViewPort);
                s.setLoadWithOverviewMode(fullSpoofSavedOverviewMode);
            } catch (Exception ignored) {
            }
            fullSpoofProbeOn = false;
            fullSpoofProbeScanArmed = false;
            fullSpoofProbeWebView = null;
            refreshFullSpoofButtonState();
            DiagLog.log("StatusCard", "全伪装探针开启异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 关闭全伪装探针：注销组合 document-start 脚本（或解除武装），把保存的原
     * 设置写回被武装的 WebView 并重载，状态清零。
     */
    private void stopFullSpoofProbe() {
        WebView wv = fullSpoofProbeWebView;
        fullSpoofProbeOn = false;
        fullSpoofProbeScanArmed = false;
        fullSpoofProbeWebView = null;
        if (fullSpoofScriptHandler != null) {
            try {
                fullSpoofScriptHandler.remove();
            } catch (Exception ignored) {
                // WebView 可能已被 LRU 回收销毁，脚本注册随实例一起消失
            }
            fullSpoofScriptHandler = null;
        }
        refreshFullSpoofButtonState();
        if (wv != null) {
            try {
                WebSettings s = wv.getSettings();
                s.setUserAgentString(fullSpoofSavedUa);
                s.setUseWideViewPort(fullSpoofSavedWideViewPort);
                s.setLoadWithOverviewMode(fullSpoofSavedOverviewMode);
                wv.reload();
            } catch (Exception ignored) {
                // WebView 可能已被 LRU 回收销毁，其设置随实例一起消失，无需恢复
            }
        }
        DiagLog.log("StatusCard", FullSpoofProbe.OFF_LINE);
    }

    /**
     * 全伪装探针回退注入挂点：由各账号 WebViewClient 的 onPageStarted 调用
     * （正式版 BuildConfig.DIAG=false，永不触发）。仅当探针开启、走的是回退
     * 通道且是被武装的那个 WebView 时，才在此尽早把组合脚本注进新文档；
     * 脚本本身幂等。局限同环境伪装探针的回退通道，模式行的 spoof 回读会
     * 如实暴露伪装有没有落地。
     */
    private void maybeInjectFullSpoofFallback(WebView view) {
        if (!fullSpoofProbeOn || fullSpoofUseDocStart) return;
        if (view != fullSpoofProbeWebView) return;
        try {
            view.evaluateJavascript(FullSpoofProbe.COMBINED_SCRIPT, null);
        } catch (Exception e) {
            DiagLog.log("StatusCard", "全伪装探针注入异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 全伪装探针的自动扫描挂点：由各账号 WebViewClient 的 onPageFinished 调用。
     * 仅当完成的是被武装的那个 WebView 且扫描待触发时，才延时
     * {@link FullSpoofProbe#SCAN_DELAY_MS} 毫秒（等 React 渲染）后执行扫描。
     */
    private void maybeRunFullSpoofProbeScan(WebView view) {
        if (!fullSpoofProbeOn || !fullSpoofProbeScanArmed) return;
        if (view != fullSpoofProbeWebView) return;
        fullSpoofProbeScanArmed = false;
        final WebView target = view;
        mainHandler.postDelayed(() -> runFullSpoofProbeScan(target),
                FullSpoofProbe.SCAN_DELAY_MS);
    }

    /**
     * 延时到点后真正扫描：先回读页面所见 UA / innerWidth / matchMedia /
     * maxTouchPoints / userAgentData 与四项伪装成败打模式行，再对同一个
     * WebView 执行状态卡扫描（结果同写 StatusCard 标签，紧跟在模式行之后）。
     * 延时期间探针被关闭或目标已换则放弃。
     */
    private void runFullSpoofProbeScan(WebView wv) {
        if (!fullSpoofProbeOn || wv != fullSpoofProbeWebView) return;
        try {
            wv.evaluateJavascript(FullSpoofProbe.MODE_SCRIPT, raw -> {
                if (!fullSpoofProbeOn || wv != fullSpoofProbeWebView) return;
                String text = ScrollProbe.decodeJsStringResult(raw);
                DiagLog.log("StatusCard", FullSpoofProbe.formatModeLine(text));
                executeStatusCardProbeOn(wv);
            });
        } catch (Exception e) {
            DiagLog.log("StatusCard", "全伪装探针执行异常: " + e.getClass().getSimpleName());
        }
    }

    /**
     * 诊断版专用：第七个浮动按钮「深挖顶部」，与前六钮同列再上移一档
     * （底距 368dp），样式与「抓滚动」一致。一次性执行（非开关式）：点它即
     * 对当前 WebView 跑一次 {@link TopDigProbe#SCRIPT}。仅 DIAG 创建，
     * 正式版零变化。
     */
    private void setupDiagTopDigButton() {
        if (!(mainContentArea instanceof FrameLayout)) return;
        TextView btn = new TextView(this);
        btn.setText(TopDigProbe.BUTTON_TEXT);
        btn.setTextSize(12);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB3000000);
        bg.setCornerRadius(dp(16));
        btn.setBackground(bg);
        btn.setPadding(dp(12), dp(7), dp(12), dp(7));
        btn.setAlpha(0.85f);
        btn.setElevation(dp(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = dp(16);
        // 与「测全伪装」（底距 320dp）同列再上移一档：按钮高约 36dp + 12dp 间隔
        lp.bottomMargin = dp(368);
        ((FrameLayout) mainContentArea).addView(btn, lp);
        diagTopDigButton = btn;
        btn.setOnClickListener(v -> executeTopDigProbeDiag());
    }

    /**
     * 诊断版专用：对当前账号 WebView 执行 TopDigProbe.SCRIPT，把旁聊页顶部
     * 区域的活动胶囊/顶部带/头像候选/命中栈/隐藏嫌疑逐行写进 DiagLog
     * （标签 TopDig）。本探针不重载、不改页面环境，前提是页面处于原生态：
     * 任一伪装探针（桌面/宽视口/环境伪装/全伪装）开启中时结果会被污染，
     * 直接跳过并打一行说明。解码复用 ScrollProbe，分行用 TopDigProbe 自带
     * 的大上限版（顶部带清单远超 3000 字符）。
     */
    private void executeTopDigProbeDiag() {
        if (desktopProbeOn || wideViewportProbeOn || envSpoofProbeOn || fullSpoofProbeOn) {
            DiagLog.log("TopDig", "TopDig 跳过: 有探针开启中");
            return;
        }
        WebView wv = currentWebView;
        if (wv == null) {
            DiagLog.log("TopDig", "无当前 WebView，探针未执行");
            return;
        }
        if (topDigRunning) {
            DiagLog.log("TopDig", "TopDig 跳过: 正在执行中");
            return;
        }
        topDigRunning = true;
        DiagLog.log("TopDig", "开始深挖当前页面顶部");
        try {
            wv.evaluateJavascript(TopDigProbe.SCRIPT, raw -> {
                topDigRunning = false;
                String text = ScrollProbe.decodeJsStringResult(raw);
                if (text == null || text.isEmpty()) {
                    DiagLog.log("TopDig", "探针无结果");
                    return;
                }
                for (String line : TopDigProbe.splitForLog(text)) {
                    DiagLog.log("TopDig", line);
                }
                DiagLog.log("TopDig", "抓取完成，去诊断页看日志");
            });
        } catch (Exception e) {
            topDigRunning = false;
            DiagLog.log("TopDig", "探针执行异常: " + e.getClass().getSimpleName());
        }
    }

    @Override
    protected void onPause() {
        stopPendingPolling();
        if (currentWebView != null && autoApproveLevel < AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            currentWebView.onPause();
        }
        // 只刷新存在存活 WebView 的账号 Cookie，避免遍历全部账号造成主线程无谓 IPC 与磁盘刷写
        try {
            if (profileStore != null) {
                for (Long aliveId : webViews.snapshot().keySet()) {
                    Profile p = profileStore.getProfile(profileName(aliveId));
                    if (p != null) p.getCookieManager().flush();
                }
            }
        } catch (Exception ignored) {
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        inBackground = true;
        if (!isChangingConfigurations() && autoApproveLevel < AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            scheduleDelayedEviction();
        }
        // 退到后台且无正在进行的语音通话/文件下载/L3 全后台保活时暂停 WebView 定时器，降低耗电
        if (currentWebView != null && !timersPaused
                && autoApproveLevel < AutoApproveHelper.LEVEL_FULL_BACKGROUND
                && activeWebDownloads.isEmpty() && !hasActiveAudioRecording()) {
            try {
                currentWebView.pauseTimers();
                timersPaused = true;
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (ResourcePolicy.shouldTrimBitmapCache(level)) {
            AvatarStore.trimMemory();
            AvatarTile.trimMemory();
            BackgroundStore.trimMemory();
        }
        if (ResourcePolicy.shouldEvictInactiveWebViewsImmediately(level)) {
            cancelDelayedEviction();
            evictInactiveWebViews(false);
        } else if (ResourcePolicy.shouldScheduleDelayedEviction(level)) {
            scheduleDelayedEviction();
        }
    }

    private void scheduleDelayedEviction() {
        if (delayedEvictPending || isFinishing() || isDestroyed()) return;
        if (webViews == null || webViews.size() <= 1) return;
        delayedEvictPending = true;
        mainHandler.postDelayed(delayedEvictRunnable, ResourcePolicy.BACKGROUND_EVICT_DELAY_MS);
        Log.i("MuseWebview", "scheduled delayed eviction in "
                + (ResourcePolicy.BACKGROUND_EVICT_DELAY_MS / 1000L) + "s");
    }

    private void cancelDelayedEviction() {
        if (delayedEvictPending) {
            mainHandler.removeCallbacks(delayedEvictRunnable);
            delayedEvictPending = false;
        }
    }

    private void resumeWebViewTimersIfNeeded() {
        if (timersPaused && currentWebView != null) {
            try {
                currentWebView.resumeTimers();
            } catch (Exception ignored) {
            }
            timersPaused = false;
        }
    }

    private boolean hasActiveAudioRecording() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            return am != null && !am.getActiveRecordingConfigurations().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private int resolveWebViewCapacity() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return ResourcePolicy.recommendedWebViewCapacity(mi.totalMem, am.isLowRamDevice());
            }
        } catch (Exception ignored) {
        }
        return 2;
    }

    /** 回收全部隐藏态非当前 WebView（保留当前账号页与所有账号的 Profile 登录数据），立即释放渲染进程内存 */
    private void evictInactiveWebViews(boolean respectRunningTasks) {
        if (webViews == null) return;
        int evicted = 0;
        boolean markedTask = false;
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            WebView wv = entry.getValue();
            if (wv == null || wv == currentWebView) continue;
            long id = entry.getKey();
            if (respectRunningTasks && taskBoardEnabled && taskBoard.hasRunningTask(id)) {
                continue;
            }
            WebView removed = webViews.remove(id);
            if (removed != null) {
                webLoaded.remove((int) id);
                destroyWebView(removed);
                evicted++;
                if (taskBoardEnabled && taskBoard.hasRunningTask(id)) {
                    taskBoard.markEvicted(id);
                    markedTask = true;
                }
            }
        }
        if (markedTask) {
            renderTaskBoard();
        }
        if (evicted > 0) {
            Log.i("MuseWebview", "trim evicted inactive count=" + evicted);
        }
    }

    private void destroyWebView(WebView view) {
        if (view == null) return;
        try {
            view.stopLoading();
            view.removeJavascriptInterface("MuseDownload");
            view.removeJavascriptInterface("MuseTask");
            view.removeJavascriptInterface("MuseCharm");
            view.setWebChromeClient(null);
            view.setWebViewClient(new WebViewClient());
            view.setDownloadListener(null);
            view.setOnLongClickListener(null);
            if (webContainer != null) webContainer.removeView(view);
            view.loadUrl("about:blank");
            view.removeAllViews();
            view.destroy();
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        exitCustomFullscreenVideo();
        if (activeContextDialog != null) {
            try {
                activeContextDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeContextDialog = null;
        }
        if (activeUpdateDialog != null) {
            try {
                activeUpdateDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeUpdateDialog = null;
        }
        if (activeUpdateCancelFlag != null) {
            activeUpdateCancelFlag.set(true);
            activeUpdateCancelFlag = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
        if (webContainer != null) webContainer.removeCallbacks(hideSplashRunnable);
        probeQueue = null;
        for (WebView popup : new ArrayList<>(transientPopups)) {
            destroyTransientPopup(popup);
        }
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            WebView view = webViews.remove(entry.getKey());
            destroyWebView(view);
        }
        currentWebView = null;
        if (fileCallback != null) {
            fileCallback.onReceiveValue(null);
            fileCallback = null;
        }
        clearPendingCameraCapture();
        if (pendingPermissionRequest != null) {
            try {
                pendingPermissionRequest.deny();
            } catch (Exception ignored) {
            }
            pendingPermissionRequest = null;
            pendingPermissionResources = null;
        }
        for (WebDownloadSession session : activeWebDownloads.values()) {
            if (session.pending != null) session.pending.abort();
        }
        activeWebDownloads.clear();
        downloadExecutor.shutdownNow();
        if (networkCallback != null) {
            try {
                ConnectivityManager cm =
                        (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {
            }
            networkCallback = null;
        }
        super.onDestroy();
    }

    /** 监听网络变化（换 Wi-Fi/蜂窝、出门回家）：变化后重新解析当前账号生效代理 */
    private void registerNetworkCallback() {
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    runOnUiThread(() -> resolveCurrentAccountProxy());
                }

                @Override
                public void onLost(Network network) {
                    runOnUiThread(() -> resolveCurrentAccountProxy());
                }
            };
            cm.registerNetworkCallback(new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(), networkCallback);
        } catch (Exception ignored) {
        }
    }

    /**
     * 解析并应用当前账号的生效代理（双地址自动切换的统一入口）：
     * 启动/切号走 switchTo 的同步回退先行，本方法负责 Auto 模式的探测定案；
     * 结果同步回 store 中的账号对象并刷新列表上的「家里/外面」标记。
     */
    private void resolveCurrentAccountProxy() {
        if (store == null || isFinishing() || isDestroyed()) return;
        Account cur = store.findById(store.getCurrentId());
        if (cur == null) {
            ProxyHelper.apply("");
            return;
        }
        final long id = cur.id;
        final String prevProxy = cur.effectiveProxy;
        ProxyHelper.resolveAndApply(cur, (account, result) -> {
            if (store == null || isFinishing() || isDestroyed()) return;
            Account now = store.findById(id);
            if (now == null) return;
            // store.reload 可能已换过对象引用，把结果同步到现行对象上
            now.effectiveProxy = result.proxy;
            now.effectiveSource = result.source;
            if (now.id != store.getCurrentId()) {
                // 已切号：过期结果刚覆盖了全局代理，立即按现行账号重新解析纠正
                resolveCurrentAccountProxy();
                return;
            }
            renderAccounts();
            // 生效代理在页面尚未加载完成时变更：重载让新代理真正接管，避免停在旧代理的错误页
            if (prevProxy != null && !result.proxy.equals(prevProxy)
                    && currentWebView != null && !webLoaded.get((int) id, false)) {
                currentWebView.reload();
            }
        });
    }

    // ---------- 下载目录配置 + 媒体与文件下载 ----------

    private void openDownloadDirPicker() {
        if (pickDownloadDirLauncher == null) return;
        try {
            String current = store != null ? store.getDownloadTreeUri() : "";
            Uri initial = (current != null && !current.isEmpty()) ? Uri.parse(current) : null;
            pickDownloadDirLauncher.launch(initial);
        } catch (Exception e) {
            toast(getString(R.string.toast_download_dir_pick_failed));
        }
    }

    private void onDownloadDirPicked(Uri treeUri) {
        if (treeUri == null || store == null) return;
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try {
            getContentResolver().takePersistableUriPermission(treeUri, flags);
        } catch (Exception ignored) {
        }
        String old = store.getDownloadTreeUri();
        String next = treeUri.toString();
        if (old != null && !old.isEmpty() && !old.equals(next)) {
            try {
                getContentResolver().releasePersistableUriPermission(Uri.parse(old), flags);
            } catch (Exception ignored) {
            }
        }
        store.setDownloadTreeUri(next);
        refreshDownloadDirUi();
        toast(getString(R.string.toast_download_dir_set,
                MediaDownloadHelper.formatTreeUriDisplay(next)));
    }

    private void resetDownloadDir() {
        if (store == null) return;
        String old = store.getDownloadTreeUri();
        if (old != null && !old.isEmpty()) {
            try {
                getContentResolver().releasePersistableUriPermission(
                        Uri.parse(old),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        store.setDownloadTreeUri("");
        refreshDownloadDirUi();
        toast(getString(R.string.toast_download_dir_reset));
    }

    private void refreshDownloadDirUi() {
        if (downloadDirPath == null || store == null) return;
        String custom = store.getDownloadTreeUri();
        boolean hasCustom = custom != null && !custom.isEmpty();
        downloadDirPath.setText(hasCustom
                ? MediaDownloadHelper.formatTreeUriDisplay(custom)
                : getString(R.string.drawer_download_dir_default));
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setVisibility(hasCustom ? View.VISIBLE : View.GONE);
        }
    }

    private static final class WebDownloadSession {
        final String token;
        final long accountId;
        final String url;
        final String userAgent;
        final String referer;
        final String contentDisposition;
        final String mimeType;
        final CookieManager cookieManager;
        final String proxy;
        final String customTreeUri;
        /** 页面为该下载指定的文件名（download 属性），命名时优先于 CD 等一切来源 */
        volatile String suggestedName;
        volatile String displayName;
        volatile boolean cancelled;
        volatile long downloadedBytes;
        volatile long totalBytes;
        volatile long lastProgressUiAt;
        MediaDownloadHelper.PendingMedia pending;

        WebDownloadSession(String token, long accountId, String url, String userAgent, String referer,
                           String contentDisposition, String mimeType,
                           CookieManager cookieManager, String proxy, String customTreeUri,
                           String displayName, String suggestedName) {
            this.token = token;
            this.accountId = accountId;
            this.url = url;
            this.userAgent = userAgent;
            this.referer = referer;
            this.contentDisposition = contentDisposition;
            this.mimeType = mimeType;
            this.cookieManager = cookieManager;
            this.proxy = proxy;
            this.customTreeUri = customTreeUri;
            this.displayName = displayName;
            this.suggestedName = suggestedName;
        }
    }

    /**
     * 诊断用 URL 摘要：只记 scheme + host + 路径最后一段 + 查询参数名列表，
     * 绝不记 query 的值（签名参数不能进日志）。仅 BuildConfig.DIAG 路径调用。
     */
    private static String describeUrlForDiag(String url) {
        if (url == null || url.isEmpty()) return "(空)";
        if (url.regionMatches(true, 0, "data:", 0, 5)) {
            int comma = url.indexOf(',');
            String meta = comma > 5 ? url.substring(5, comma) : "";
            return "data:(" + meta + ", 共" + url.length() + "字符)";
        }
        boolean blob = url.regionMatches(true, 0, "blob:", 0, 5);
        String target = blob ? url.substring(5) : url;
        try {
            URI u = URI.create(target.trim());
            StringBuilder sb = new StringBuilder();
            if (blob) sb.append("blob:");
            sb.append(u.getScheme() == null ? "?" : u.getScheme()).append("://");
            sb.append(u.getHost() == null ? "?" : u.getHost());
            String path = u.getPath();
            if (path != null && !path.isEmpty()) {
                int slash = path.lastIndexOf('/');
                sb.append("/…/").append(slash >= 0 ? path.substring(slash + 1) : path);
            }
            String rawQuery = u.getRawQuery();
            if (rawQuery != null && !rawQuery.isEmpty()) {
                List<String> names = new ArrayList<>();
                for (String pair : rawQuery.split("&")) {
                    int eq = pair.indexOf('=');
                    names.add(eq >= 0 ? pair.substring(0, eq) : pair);
                }
                sb.append(" ?参数名=").append(names);
            }
            return sb.toString();
        } catch (Exception e) {
            return "(不可解析的URL, len=" + url.length() + ")";
        }
    }

    /** 诊断用截断：Content-Disposition 原文进日志的上限（文件名头，安全） */
    private static String truncateForDiag(String s, int max) {
        if (s == null) return "(无)";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    /** 存入页面回传的 blob 指定名（桥回调线程调用，做基本清洗与长度上限） */
    private void noteBlobSuggestedName(String url, String name) {
        if (url == null || name == null) return;
        String n = name.trim();
        if (n.isEmpty() || n.length() > 300) return;
        blobSuggestedNames.put(url, n);
    }

    /** 按 url 查页面指定名（DownloadListener 路径用）；无记录返回 null */
    private String suggestedNameFor(String url) {
        if (url == null) return null;
        return blobSuggestedNames.get(url);
    }

    private void handleWebDownload(WebView view, long accountId, String url,
                                   String userAgent, String contentDisposition, String mimeType) {
        if (url == null || url.trim().isEmpty()) return;
        final String suggestedName = suggestedNameFor(url);
        if (BuildConfig.DIAG) {
            DiagLog.log("Download", "入口 handleWebDownload: url=" + describeUrlForDiag(url)
                    + " | CD=" + truncateForDiag(contentDisposition, 200)
                    + " | mime=" + (mimeType == null ? "(无)" : mimeType)
                    + " | sug=" + (suggestedName == null ? "(无)" : suggestedName));
        }
        final String customTreeUri = store != null ? store.getDownloadTreeUri() : "";
        MediaDownloadHelper.Destination preview = MediaDownloadHelper.resolveDestination(
                url, contentDisposition, mimeType, null, suggestedName);

        // 1. data: URL 直接本地解码写入（优先用户配置目录，未配置走默认 MediaStore）
        if (url.regionMatches(true, 0, "data:", 0, 5)) {
            showDownloadProgressBanner(null, preview.fileName, 0L, 0L);
            downloadExecutor.execute(() -> {
                MediaDownloadHelper.PendingMedia pending = null;
                try {
                    MediaDownloadHelper.DataUrlPayload payload = MediaDownloadHelper.parseDataUrl(url);
                    if (payload == null || payload.bytes.length == 0) {
                        throw new IOException("Invalid data URL");
                    }
                    MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                            url, contentDisposition, payload.mimeType, null);
                    pending = MediaDownloadHelper.openPendingDownload(
                            getApplicationContext(), dest, customTreeUri);
                    pending.out.write(payload.bytes);
                    MediaDownloadHelper.SavedMedia saved = pending.commit();
                    runOnUiThread(() -> showDownloadSavedBanner(saved));
                } catch (Exception e) {
                    if (pending != null) pending.abort();
                    Log.w("MuseDownload", "data download failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        hideDownloadBannerAnimated();
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
            return;
        }

        // 在主线程提取该账号的 Profile CookieManager 与代理（androidx ProfileStore 要求主线程访问）
        CookieManager accountCookies = null;
        String accountProxy = "";
        try {
            Profile p = profileStore != null ? profileStore.getProfile(profileName(accountId)) : null;
            if (p != null) accountCookies = p.getCookieManager();
            Account acct = store != null ? store.findById(accountId) : null;
            if (acct != null) {
                accountProxy = acct.effectiveProxy != null
                        ? acct.effectiveProxy : ProxyHelper.networkAwareFallback(acct).proxy;
            }
        } catch (Exception ignored) {
        }

        // 2. blob: 与 http(s): 优先在当前 WebView 内流式 fetch（复用账号独立 Profile Cookie 与代理）
        //    若 http(s): 遇跨域 CORS 失败，onFetchFailed 会自动无缝回退原生流式下载或公共 DownloadManager
        String token = UUID.randomUUID().toString();
        String referer = view != null ? view.getUrl() : START_URL;
        WebDownloadSession session = new WebDownloadSession(
                token, accountId, url, userAgent, referer, contentDisposition, mimeType,
                accountCookies, accountProxy, customTreeUri, preview.fileName, suggestedName);
        activeWebDownloads.put(token, session);
        showDownloadProgressBanner(token, preview.fileName, 0L, 0L);
        if (view != null) {
            view.evaluateJavascript(MediaDownloadHelper.buildWebFetchDownloadScript(token, url), null);
        } else {
            fallbackNativeDownload(session);
        }
    }

    private void notifyDownloadProgressThrottled(WebDownloadSession session, boolean force) {
        if (session == null || session.cancelled) return;
        long now = SystemClock.uptimeMillis();
        if (!force && (now - session.lastProgressUiAt) < 150L) return;
        session.lastProgressUiAt = now;
        final String token = session.token;
        final String name = session.displayName;
        final long done = session.downloadedBytes;
        final long total = session.totalBytes;
        runOnUiThread(() -> {
            if (!session.cancelled && token.equals(bannerDownloadToken)) {
                showDownloadProgressBanner(token, name, done, total);
            }
        });
    }

    private void cancelActiveDownload(String token) {
        if (token == null) return;
        if (UPDATE_DOWNLOAD_TOKEN.equals(token)) {
            if (activeUpdateCancelFlag != null) {
                activeUpdateCancelFlag.set(true);
                activeUpdateCancelFlag = null;
            }
            if (token.equals(bannerDownloadToken)) {
                bannerDownloadToken = null;
                bannerShowsApkReady = false;
                hideDownloadBannerAnimated();
            }
            toast(getString(R.string.toast_download_cancelled));
            return;
        }
        WebDownloadSession session = activeWebDownloads.remove(token);
        if (session != null) {
            session.cancelled = true;
            downloadExecutor.execute(() -> {
                if (session.pending != null) {
                    session.pending.abort();
                    session.pending = null;
                }
            });
        }
        if (token.equals(bannerDownloadToken)) {
            bannerDownloadToken = null;
            bannerShowsApkReady = false;
            hideDownloadBannerAnimated();
        }
        toast(getString(R.string.toast_download_cancelled));
    }

    private final class MuseTaskBridge {
        private final long accountId;

        MuseTaskBridge(long accountId) {
            this.accountId = accountId;
        }

        @JavascriptInterface
        public void onTaskEvent(String json) {
            if ((!taskBoardEnabled && !completionSoundEnabled)
                    || json == null || json.length() > 16_384) return;
            TaskBoardStore.ParsedTaskEvent ev = TaskBoardStore.parseEventJson(json);
            if (ev == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (store.findById(accountId) == null) return;
                if ("started".equals(ev.type)) {
                    probeActiveAccounts.add(accountId);
                } else if ("completed".equals(ev.type)) {
                    probeActiveAccounts.remove(accountId);
                    // 完成铃声独立于任务面板：后台账号完成同样响（事件来自该账号自己的 WebView）
                    maybePlayCompletionSound(accountId, ev.url);
                }
                if (!taskBoardEnabled) return;
                WebView wv = webViews.snapshot().get(accountId);
                if (wv == null) return;
                String currentUrl = wv.getUrl();
                if (currentUrl != null && !currentUrl.isEmpty() && !MuseUrlHelper.isMusePage(currentUrl)) {
                    return;
                }
                boolean changed = taskBoard.reportEvent(
                        accountId,
                        ev.type,
                        ev.url,
                        ev.title,
                        ev.summary,
                        System.currentTimeMillis());
                if (!changed) return;
                if ("completed".equals(ev.type)
                        && wv != currentWebView
                        && !shouldKeepInactiveWebViewAlive(accountId)) {
                    wv.onPause();
                    wv.setVisibility(View.GONE);
                }
                renderTaskBoard();
            });
        }
    }

    /**
     * v1.5.20：把原生悬浮状态卡挂到 mainContentArea 顶层（WebView 之上、顶部居中），初始隐藏。
     * debug21：topMargin 改回 6dp 与原装卡位置对齐——debug20 下移到
     * 54dp 后真机对比原装卡位置是错位且被遮挡的；防遮挡改走层级手段
     * （卡自身 elevation 24dp + 每次 showCard 时 bringToFront，见
     * ThreadStatusCardView）。状态胶囊的接近实心底色保留 debug20 的。
     */
    private void setupThreadStatusCardView() {
        if (!(mainContentArea instanceof FrameLayout)) return;
        ThreadStatusCardView card = new ThreadStatusCardView(this);
        card.setTapCallback(this::onThreadStatusCardTap);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(6);
        ((FrameLayout) mainContentArea).addView(card, lp);
        threadStatusCardView = card;
    }

    /**
     * 悬浮卡点击（debug29 改面板模式）：debug22 的「借用主会话真卡」
     * 已被用户否决；debug25–28 的「旁聊常驻宽布局」也被用户否决
     * （整个界面缩到约 1/3 没法日常用）。定版形态：旁聊平时正常
     * 手机布局、悬浮卡只显示状态；点卡才进入**面板模式**——临时把
     * 当前旁聊页切到宽布局（原装卡随之渲染），再对当前页执行
     * CharmHarvestHelper.buildInPageCardTapScript()（step1 轮询等
     * 卡出现后点卡本体）打开状态屏；面板关掉（探针报 closed）/
     * 离开旁聊/切号/脚本失败时退出面板模式、恢复正常布局。全程不
     * 离开旁聊页。
     */
    private void onThreadStatusCardTap() {
        WebView wv = currentWebView;
        if (wv == null) return;
        if (BuildConfig.DIAG) DiagLog.log("CharmCard", "card tap");
        String url = wv.getUrl();
        long acct = store != null ? store.getCurrentId() : -1;
        if (WideLayoutHelper.shouldEnterPanelMode(url, panelModeWebView == wv)) {
            enterPanelMode(wv, acct, url);
        }
        wv.evaluateJavascript(CharmHarvestHelper.buildInPageCardTapScript(), null);
    }

    /** 宽布局基准宽（px）：webContainer 实测宽，无效时用屏幕宽——updateWideLayout 与面板模式共用 */
    private int wideBaseWidthPx() {
        int baseW = webContainer != null ? webContainer.getWidth() : 0;
        if (baseW <= 0) baseW = getResources().getDisplayMetrics().widthPixels;
        return baseW;
    }

    /**
     * 进入面板模式（主线程）：记住目标 WebView/账号/旁聊与本次的布局
     * 放大倍数，然后经 updateWideLayout 把宽布局应用上去（其 want
     * 判定只认 panelModeWebView）。悬浮卡随即被宽布局闸门收掉，页
     * 面重排后 tap 脚本 step1 轮询点出原装卡。
     */
    private void enterPanelMode(WebView wv, long accountId, String url) {
        panelModeWebView = wv;
        panelModeAccountId = accountId;
        panelModeThreadId = MuseUrlHelper.threadId(url);
        float density = getResources().getDisplayMetrics().density;
        panelFactor = WideLayoutHelper.computeFactor(wideBaseWidthPx(), density);
        panelSeenOpen = false;
        clearPanelFrameState();
        panelModeSession++;
        if (BuildConfig.DIAG) {
            DiagLog.log("CharmCard", "panelmode on acct=" + accountId + " reason=card-tap");
        }
        updateWideLayout(wv, accountId, url);
    }

    /**
     * 退出面板模式（主线程）：清状态后经 updateWideLayout 恢复正常
     * 布局（缩放/平移/文字缩放/LayoutParams 一并复位）。reason 进
     * DIAG 日志：panel-closed / url-left / account-switch /
     * tap-failed / back-key。非当前面板模式的 WebView 调用直接忽略。
     */
    private void exitPanelMode(WebView wv, String reason) {
        if (wv == null || panelModeWebView != wv) return;
        long acct = panelModeAccountId;
        clearPanelModeState();
        if (BuildConfig.DIAG) {
            DiagLog.log("CharmCard", "panelmode off acct=" + acct + " reason=" + reason);
        }
        updateWideLayout(wv, acct, wv.getUrl());
    }

    /** 清面板模式全部状态（不出日志、不动布局；updateWideLayout 的 URL 退出路径用） */
    private void clearPanelModeState() {
        panelModeWebView = null;
        panelModeAccountId = -1;
        panelModeThreadId = null;
        panelFactor = 1.0;
        panelSeenOpen = false;
        clearPanelFrameState();
        panelModeSession++;
    }

    /** 清取景自校正状态（debug32；进/出面板模式时调用） */
    private void clearPanelFrameState() {
        panelFrameCount = 0;
        lastPanelFrameL = 0;
        lastPanelFrameT = 0;
        lastPanelFrameW = 0;
        lastPanelFrameH = 0;
        lastPanelTabs = 0;
        lastPanelTabL = 0;
        lastPanelTabT = 0;
        lastPanelTabW = 0;
        lastPanelTabH = 0;
    }

    /**
     * 取景放大（debug29，debug32 自校正）：探针报面板打开且带回
     * 面板 rect 后，把面板区域放大贴满屏幕——布局宽保持 1280
     * 不变，只换 WebView 的总缩放与平移（换算在 WideLayoutHelper：
     * frameRectUnion 先把 panel rect 与页签/头部区域取并集，防
     * 头部落在 panel rect 之外被裁；frameScale 钳 [1/factor, 1.6]；
     * frameTranslation 让并集左/上缘对齐屏幕左/上缘）。网页版
     * 状态屏在桌面布局里只是右侧边栏、直接看太小，取景后接近
     * 官方 App 的全屏手机比例。不再一生只取景一次：同一面板会话
     * 内 rect/tab 变化超阈值时有限次重取景（shouldReframe，
     * 最多 FRAME_MAX_COUNT 次），覆盖打开动画中途 rect、头部
     * 迟到渲染等情况；无变化不重取，防抖动。退出面板模式时由
     * updateWideLayout 恢复分支一并复位。
     */
    private void applyPanelFraming(WebView wv, CharmHarvestStore.ParsedActivity ev) {
        panelSeenOpen = true;
        if (ev.panelRectW <= 0 || ev.panelRectH <= 0) return;
        WideLayoutHelper.FrameRect fr = WideLayoutHelper.frameRectUnion(
                ev.panelRectL, ev.panelRectT, ev.panelRectW, ev.panelRectH,
                ev.panelTabs, ev.panelTabL, ev.panelTabT, ev.panelTabW, ev.panelTabH);
        if (!WideLayoutHelper.shouldReframe(panelFrameCount,
                lastPanelFrameL, lastPanelFrameT, lastPanelFrameW, lastPanelFrameH,
                lastPanelTabs, lastPanelTabL, lastPanelTabT, lastPanelTabW, lastPanelTabH,
                fr, ev.panelTabs, ev.panelTabL, ev.panelTabT, ev.panelTabW, ev.panelTabH)) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        double screenCss = WideLayoutHelper.cssWidthNow(wideBaseWidthPx(), density);
        double scale2 = WideLayoutHelper.frameScale(fr.w, screenCss, panelFactor);
        float tx = WideLayoutHelper.frameTranslation(fr.l, scale2, density);
        float ty = WideLayoutHelper.frameTranslation(fr.t, scale2, density);
        wv.setScaleX((float) scale2);
        wv.setScaleY((float) scale2);
        wv.setTranslationX(tx);
        wv.setTranslationY(ty);
        panelFrameCount++;
        lastPanelFrameL = fr.l;
        lastPanelFrameT = fr.t;
        lastPanelFrameW = fr.w;
        lastPanelFrameH = fr.h;
        lastPanelTabs = ev.panelTabs;
        lastPanelTabL = ev.panelTabL;
        lastPanelTabT = ev.panelTabT;
        lastPanelTabW = ev.panelTabW;
        lastPanelTabH = ev.panelTabH;
        if (BuildConfig.DIAG) {
            DiagLog.log("CharmCard", (panelFrameCount <= 1 ? "panel frame" : "panel reframe")
                    + " count=" + panelFrameCount
                    + " scale=" + (Math.round(scale2 * 1000.0) / 1000.0)
                    + " tx=" + Math.round(tx) + " ty=" + Math.round(ty)
                    + " rect=" + fr.l + "," + fr.t + " " + fr.w + "x" + fr.h
                    + " panelRect=" + ev.panelRectL + "," + ev.panelRectT
                    + " " + ev.panelRectW + "x" + ev.panelRectH
                    + " tabs=" + ev.panelTabs
                    + " tabRect=" + ev.panelTabL + "," + ev.panelTabT
                    + " " + ev.panelTabW + "x" + ev.panelTabH);
        }
    }

    /**
     * 面板模式下的 Android 返回键（debug29）：先请页面自己关面板
     * （buildPanelCloseScript 点关闭按钮/派发 Escape）——探针报
     * closed 后走 panel-closed 常规退出，时序最顺；页面回 "0"（没
     * 找到面板可关）则立即退出面板模式；另挂 1.2 秒兜底：仍在同一
     * 次面板模式里就直接退出，防页面关不掉时返回键像失灵。
     */
    private void onPanelModeBackPressed() {
        final WebView wv = panelModeWebView;
        if (wv == null) return;
        final int session = panelModeSession;
        if (BuildConfig.DIAG) {
            DiagLog.log("CharmCard", "panel back acct=" + panelModeAccountId);
        }
        wv.evaluateJavascript(CharmHarvestHelper.buildPanelCloseScript(), value -> {
            if (!"\"1\"".equals(value)) exitPanelMode(wv, "back-key");
        });
        mainHandler.postDelayed(() -> {
            if (panelModeSession == session) exitPanelMode(wv, "back-key");
        }, 1200);
    }

    /**
     * 旁聊宽布局（debug25 引入，debug29 改面板模式按需触发）：把
     * WebView 本体按目标 CSS 宽（WideLayoutHelper.TARGET_CSS_WIDTH，
     * 现 1280——768 真机只翻外壳、1280 实证头像卡渲染且能点）放大
     * 布局、再以 View 缩放贴回屏幕，页面看到的布局视口真实变大，
     * 头像组件按桌面规则渲染，状态屏恢复它唯一的入口。
     *
     * debug29 起 want 只认**面板模式**（panelModeWebView == wv）：
     * 旁聊页加载/SPA 导航不再自动应用宽布局，平时是正常手机布局；
     * 点悬浮卡进入面板模式才应用，退出即完整恢复（MATCH_PARENT +
     * scale 1 + translation 0 + 文字缩放 100）。本方法开头先判面板
     * 模式的 URL 退出：该页离开进入时的旁聊（threadId 变样）先清
     * 面板模式并打 panelmode off 日志，再按 want=false 走恢复。
     *
     * 挂钩：各账号 WebViewClient 的 onPageStarted / doUpdateVisitedHistory
     * （SPA 跳转）/ onPageFinished 兜底 + switchTo 切号校正。应用状态
     * 以 LayoutParams.width 为准（WideLayoutHelper.isWideLayoutApplied：
     * 应用=明确像素宽、恢复/新建=MATCH_PARENT）——debug29 的取景放大
     * 会把 View scale 改到约 1.0，旧 scaleX 判据会误判未应用、钩子
     * 重入时把取景冲掉；布局宽度不被取景触碰，判据稳定。本方法幂
     * 等，want 与现状一致时直接返回。纯计算在 WideLayoutHelper。
     *
     * debug26 两点保留：①应用时同步 setTextZoom 150 把撑宽后变小
     * 的字放大、恢复时设回 100；②状态实际切换且是当前页时立即
     * refreshThreadStatusCard()——开宽布局的瞬间把悬浮卡收掉
     * （refresh 内有闸门），不等下一次活动回传。
     */
    private void updateWideLayout(WebView wv, long accountId, String url) {
        if (wv == null) return;
        // debug29：面板模式的 URL 退出——该页已离开进入时的旁聊，先清
        // 面板模式（并记日志），下面自然按 want=false 恢复布局
        if (panelModeWebView == wv
                && WideLayoutHelper.shouldExitOnUrlChange(panelModeThreadId, url)) {
            long pmAcct = panelModeAccountId;
            clearPanelModeState();
            if (BuildConfig.DIAG) {
                DiagLog.log("CharmCard", "panelmode off acct=" + pmAcct + " reason=url-left");
            }
        }
        boolean want = panelModeWebView == wv;
        ViewGroup.LayoutParams lpNow = wv.getLayoutParams();
        boolean applied = WideLayoutHelper.isWideLayoutApplied(
                lpNow != null ? lpNow.width : ViewGroup.LayoutParams.MATCH_PARENT);
        if (want == applied) return;
        if (want) {
            int baseW = wideBaseWidthPx();
            int baseH = webContainer != null ? webContainer.getHeight() : 0;
            if (baseH <= 0) {
                baseH = getResources().getDisplayMetrics().heightPixels;
            }
            float density = getResources().getDisplayMetrics().density;
            double factor = WideLayoutHelper.computeFactor(baseW, density);
            if (factor <= 1.0) return; // 本已够宽（如平板），无需处理
            ViewGroup.LayoutParams lp = wv.getLayoutParams();
            FrameLayout.LayoutParams flp = lp instanceof FrameLayout.LayoutParams
                    ? (FrameLayout.LayoutParams) lp
                    : new FrameLayout.LayoutParams(baseW, baseH);
            flp.width = WideLayoutHelper.scaledSize(baseW, factor);
            flp.height = WideLayoutHelper.scaledSize(baseH, factor);
            wv.setLayoutParams(flp);
            wv.setPivotX(0f);
            wv.setPivotY(0f);
            float scale = WideLayoutHelper.viewScale(factor);
            wv.setScaleX(scale);
            wv.setScaleY(scale);
            wv.setTranslationX(0f);
            wv.setTranslationY(0f);
            // debug26：布局撑宽后字变小，文字放大补回可读/可点尺寸（恢复分支设回 100）
            wv.getSettings().setTextZoom(WideLayoutHelper.textZoomFor(true));
            if (BuildConfig.DIAG) {
                DiagLog.log("CharmCard", "wide on acct=" + accountId
                        + " factor=" + (Math.round(factor * 1000.0) / 1000.0)
                        + " base=" + baseW + "x" + baseH
                        + " layout=" + flp.width + "x" + flp.height
                        + " tz=" + WideLayoutHelper.textZoomFor(true));
            }
        } else {
            ViewGroup.LayoutParams lp = wv.getLayoutParams();
            if (lp != null) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                wv.setLayoutParams(lp);
            }
            wv.setScaleX(1f);
            wv.setScaleY(1f);
            wv.setPivotX(0f);
            wv.setPivotY(0f);
            // debug29：取景放大的平移一并复位（无取景时本就是 0，无副作用）
            wv.setTranslationX(0f);
            wv.setTranslationY(0f);
            // debug26：文字缩放同步恢复
            wv.getSettings().setTextZoom(WideLayoutHelper.textZoomFor(false));
            if (BuildConfig.DIAG) {
                DiagLog.log("CharmCard", "wide off acct=" + accountId);
            }
        }
        // debug26：状态刚切换且正是当前显示的页 → 立即重判悬浮卡显隐
        // （开启瞬间收卡、关闭后按原逻辑恢复显示）；refresh 内部自带空守卫。
        if (wv == currentWebView) refreshThreadStatusCard();
    }

    /**
     * 悬浮状态卡显隐/内容总判定（幂等，媒体去重在 View 内）：
     * debug26 前置闸门：当前 WebView 处于宽布局应用态时强制隐藏（真卡
     * 已在页内、悬浮卡同位会吃掉它的点击），优先于下面全部判定。
     * 当前页是真实旁聊（/thread/<id>，排除 new）+ 该页活动报告已到且与
     * 当前 thread 对得上且页面没有原生卡 + 该账号有采集数据（助手名 +
     * 任一可用媒体）才显示；其余一律隐藏。
     * working 时状态文案优先用任务胶囊文本，其次采集到的工作状态文本；
     * 媒体按 working/idle 从采集映射里挑，对侧缺失时互为兜底。
     * 媒体链（debug19）：localPath 落盘文件 → http(s) video → candidates
     * 逐个 → poster/image 远程图 → 账号本地头像 → 隐藏。
     * DIAG 下每次刷新打一行 CharmCard 日志（reason/media/status），
     * 便于真机判读卡为什么没出、用了哪路媒体。
     */
    private void refreshThreadStatusCard() {
        ThreadStatusCardView card = threadStatusCardView;
        if (card == null || charmStore == null || store == null) return;
        // debug26 闸门：宽布局生效时真卡已在页内顶部正中渲染，悬浮卡恰好
        // 同位压在它上面会吃掉点击（debug25 真机：卡出来了、点它没反应，
        // 用户明确要求去掉）——强制隐藏，不依赖探针 nativeCard（它在
        // debug25 真机上没生效）。debug29：宽布局只存在于面板模式内，
        // 闸门以面板模式标志为主判据（取景放大后 View scale 约 1.0，
        // 旧 scaleX 判据会漏判、让卡盖回面板上），scaleX 判据留作兜底。
        // 退出面板模式后本闸门自然放行，下方原有显示逻辑恢复。
        boolean panelActive = panelModeWebView != null && panelModeWebView == currentWebView;
        if (WideLayoutHelper.shouldHideCard(panelActive || (currentWebView != null
                && WideLayoutHelper.isWideApplied(currentWebView.getScaleX())))) {
            card.hideCard();
            logCharmCardDiag("hide", "wide-layout", "none", "");
            return;
        }
        Account cur = store.findById(store.getCurrentId());
        String url = currentWebView != null ? currentWebView.getUrl() : null;
        String tid = url != null ? MuseUrlHelper.threadId(url) : null;
        if (cur == null || tid == null || "new".equals(tid)) {
            card.hideCard();
            logCharmCardDiag("hide", "not-thread", "none", "");
            return;
        }
        CharmHarvestStore.ParsedActivity act = threadActivityCache.get(cur.id, tid);
        if (act == null) {
            card.hideCard();
            logCharmCardNoActivity(tid);
            return;
        }
        if (act.nativeCard) {
            card.hideCard();
            logCharmCardDiag("hide", "native-card", "none", "");
            return;
        }
        CharmHarvestStore.Harvest harvest = charmStore.load(cur.id);
        if (harvest == null || harvest.name.isEmpty()) {
            card.hideCard();
            logCharmCardDiag("hide", "no-harvest", "none", "");
            return;
        }
        boolean working = act.working;
        CharmHarvestStore.PickedMedia picked = working
                ? CharmHarvestStore.pickWorking(harvest)
                : CharmHarvestStore.pickIdle(harvest);
        if (picked == null) {
            picked = working
                    ? CharmHarvestStore.pickIdle(harvest)
                    : CharmHarvestStore.pickWorking(harvest);
        }
        if (picked == null) picked = CharmHarvestStore.pickAny(harvest);
        String statusText;
        if (working) {
            if (!act.taskText.isEmpty()) {
                statusText = act.taskText;
            } else if (picked != null && !picked.statusText.isEmpty()) {
                statusText = picked.statusText;
            } else {
                statusText = "工作中";
            }
        } else {
            CharmHarvestStore.PickedMedia idlePick = CharmHarvestStore.pickIdle(harvest);
            statusText = idlePick != null && !idlePick.statusText.isEmpty()
                    ? idlePick.statusText : "空闲中";
        }
        // 媒体链逐级判定（mediaKind 供 DIAG 日志标明最终命中的一路）
        CharmHarvestStore.MediaEntry entry = picked != null ? picked.entry : null;
        String localPath = null;
        String mediaKind = "none";
        if (entry != null && !entry.localPath.isEmpty()) {
            File f = new File(entry.localPath);
            if (f.isFile() && f.length() > 0) {
                localPath = entry.localPath;
                // debug20：本地媒体细分——图片文件记 local-img，视频仍记 local
                mediaKind = CharmBlobAssembler.isImagePath(localPath) ? "local-img" : "local";
            }
        }
        List<String> videoUrls = CharmHarvestStore.playableUrls(entry);
        if ("none".equals(mediaKind) && !videoUrls.isEmpty()) {
            mediaKind = entry != null && !entry.video.isEmpty()
                    && entry.video.equals(videoUrls.get(0)) ? "https" : "cand";
        }
        String still = CharmHarvestStore.pickStillImage(harvest, picked);
        if ("none".equals(mediaKind) && still != null) mediaKind = "image";
        Bitmap localAvatar = AvatarStore.load(this, cur.id);
        if ("none".equals(mediaKind) && localAvatar != null) mediaKind = "avatar";
        if (localPath == null && videoUrls.isEmpty() && still == null && localAvatar == null) {
            card.hideCard();
            logCharmCardDiag("hide", "no-media", "none", statusText);
            return;
        }
        card.showCard(new ThreadStatusCardView.Model(
                harvest.name, statusText, videoUrls, still, localAvatar, darkTheme,
                localPath));
        logCharmCardDiag("show", "ok", mediaKind, statusText);
    }

    private static void logCharmCardDiag(String action, String reason, String media,
                                         String status) {
        if (BuildConfig.DIAG) {
            DiagLog.log("CharmCard", "card " + action + " reason=" + reason
                    + " media=" + media + " status=" + status);
        }
    }

    /** no-activity 专用日志（debug21）：附当前 threadId 与活动缓存条数，便于定位「有的旁聊不出卡」 */
    private void logCharmCardNoActivity(String tid) {
        if (BuildConfig.DIAG) {
            DiagLog.log("CharmCard", "card hide reason=no-activity media=none status="
                    + " tid=" + tid + " cached=" + threadActivityCache.size());
        }
    }

    /**
     * blob 字节回传触发判定（主线程调用）：该状态有 blobRef/imageBlobRef、
     * 无任何 http(s) 可播/可显媒体、本地无落盘文件时，请页面把 blob
     * 字节回传。冷却键含 blobRef（debug20 防饥饿）：同一组 ref 60 秒内
     * 不重复请求；页面换了新 blobRef 即视为新键、可立即再请求——修
     * debug19「同状态首次失败后新 ref 到达仍被冷却饿死」。页面侧对同一
     * ref 成功只传一次、失败回 reject 事件，这里是第二道闸。
     */
    private void maybeRequestCharmBlob(long accountId, String statusText) {
        if (statusText == null || statusText.isEmpty() || charmStore == null) return;
        CharmHarvestStore.Harvest h = charmStore.load(accountId);
        if (h == null) return;
        CharmHarvestStore.MediaEntry entry = h.byStatus.get(statusText);
        if (!CharmHarvestStore.needsBlobFetch(entry)) return;
        String key = CharmHarvestStore.blobCooldownKey(accountId, statusText, entry);
        long now = System.currentTimeMillis();
        Long last = charmBlobRequestedAt.get(key);
        if (last != null && now - last < 60_000L) return;
        charmBlobRequestedAt.put(key, now);
        WebView wv = webViews.snapshot().get(accountId);
        if (wv == null) return;
        wv.evaluateJavascript(
                "window.__museCharmHarvest&&window.__museCharmHarvest.requestBlob("
                        + JSONObject.quote(statusText) + ");", null);
        if (BuildConfig.DIAG) {
            DiagLog.log("CharmCard", "blob request acct=" + accountId
                    + " status=" + statusText);
        }
    }

    /** blob 成品落盘：filesDir/charm/<accountId>/<状态>.<ext>，先写 .tmp 再改名，失败清半成品 */
    private String writeCharmBlobFile(long accountId, CharmBlobAssembler.Assembled done) {
        File tmp = null;
        try {
            File dir = new File(new File(getFilesDir(), "charm"), String.valueOf(accountId));
            if (!dir.exists() && !dir.mkdirs()) return null;
            File out = new File(dir, CharmBlobAssembler.fileNameFor(done.status, done.mime));
            tmp = new File(dir, out.getName() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(done.data);
            }
            if (tmp.length() != done.data.length) {
                tmp.delete();
                return null;
            }
            if (out.exists() && !out.delete()) {
                tmp.delete();
                return null;
            }
            if (!tmp.renameTo(out)) {
                tmp.delete();
                return null;
            }
            return out.getAbsolutePath();
        } catch (Exception e) {
            if (tmp != null) tmp.delete();
            return null;
        }
    }

    /** MuseCharm 桥：接收采集脚本（onHarvest）、活动观察脚本（onActivity）、blob 回传（onBlobBegin/Chunk/End/Reject）与卡点击步进（onTapStep）的回传 */
    private final class MuseCharmBridge {
        private final long accountId;

        MuseCharmBridge(long accountId) {
            this.accountId = accountId;
        }

        @JavascriptInterface
        public void onHarvest(String json) {
            if (json == null || json.length() > 16_384) return;
            CharmHarvestStore.ParsedHarvest ev = CharmHarvestStore.parseHarvestJson(json);
            if (ev == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (store.findById(accountId) == null || charmStore == null) return;
                charmStore.reportHarvest(accountId, ev, System.currentTimeMillis());
                if (BuildConfig.DIAG) {
                    String cand = "-";
                    if (!ev.candidates.isEmpty()) {
                        cand = truncateForDiag(ev.candidates.get(0), 80);
                        if (ev.candidates.size() > 1) {
                            cand += "," + truncateForDiag(ev.candidates.get(1), 80);
                        }
                    }
                    DiagLog.log("CharmCard", "harvest acct=" + accountId
                            + " name=" + ev.name + " status=" + ev.statusText
                            + " src=" + truncateForDiag(ev.videoSrc, 80)
                            + " img=" + truncateForDiag(ev.imageSrc, 80)
                            + " poster=" + truncateForDiag(ev.poster, 80)
                            + " cand=" + cand
                            + " candidates=" + ev.candidates.size()
                            + " tap=" + truncateForDiag(ev.tapHref, 60)
                            + " tapInfo=" + truncateForDiag(ev.tapInfo, 600));
                }
                maybeRequestCharmBlob(accountId, ev.statusText);
                if (accountId == store.getCurrentId()) refreshThreadStatusCard();
            });
        }

        /** blob 回传分片 1/3：开会话（组装器校验 mime/size，非法即不开） */
        @JavascriptInterface
        public void onBlobBegin(String json) {
            if (json == null || json.length() > 4096) return;
            CharmBlobAssembler.BeginInfo info = CharmBlobAssembler.parseBlobBegin(json);
            if (info == null) return;
            charmBlobAssembler.begin(accountId, info, System.currentTimeMillis());
        }

        /** blob 回传分片 2/3：单片 base64 ≤12KB，整条消息上限 20KB */
        @JavascriptInterface
        public void onBlobChunk(String json) {
            if (json == null || json.length() > 20_480) return;
            CharmBlobAssembler.ChunkInfo info = CharmBlobAssembler.parseBlobChunk(json);
            if (info == null) return;
            charmBlobAssembler.chunk(info);
        }

        /** blob 回传分片 3/3：组装校验通过 → 后台落盘 → 回填 localPath 并刷新卡 */
        @JavascriptInterface
        public void onBlobEnd(String json) {
            if (json == null || json.length() > 4096) return;
            CharmBlobAssembler.EndInfo info = CharmBlobAssembler.parseBlobEnd(json);
            if (info == null) return;
            CharmBlobAssembler.Assembled done = charmBlobAssembler.end(info);
            if (done == null) return;
            downloadExecutor.execute(() -> {
                String path = writeCharmBlobFile(done.accountId, done);
                if (path == null) return;
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (store == null || store.findById(done.accountId) == null
                            || charmStore == null) return;
                    if (charmStore.setLocalPath(done.accountId, done.status, path)) {
                        if (BuildConfig.DIAG) {
                            DiagLog.log("CharmCard", "blob saved acct=" + done.accountId
                                    + " status=" + done.status
                                    + " mime=" + done.mime
                                    + " bytes=" + done.data.length);
                        }
                        if (done.accountId == store.getCurrentId()) {
                            refreshThreadStatusCard();
                        }
                    }
                });
            });
        }

        /**
         * blob 回传失败事件（debug20）：页面侧 fetch 失败/类型不符/超限时
         * 回传，让 DIAG 日志能看到原因，不再像 debug19 那样静默丢弃。
         */
        @JavascriptInterface
        public void onBlobReject(String json) {
            if (json == null || json.length() > 4096) return;
            CharmBlobAssembler.RejectInfo info = CharmBlobAssembler.parseBlobReject(json);
            if (info == null) return;
            if (BuildConfig.DIAG) {
                DiagLog.log("CharmCard", "blob rejected acct=" + accountId
                        + " status=" + info.status + " reason=" + info.reason);
            }
        }

        /** 悬浮卡页内点击的步进回传（debug23）：每步一行 tap step 日志 */
        @JavascriptInterface
        public void onTapStep(String json) {
            if (json == null || json.length() > 4096) return;
            CharmHarvestStore.ParsedTapStep ev = CharmHarvestStore.parseTapStepJson(json);
            if (ev == null) return;
            if (BuildConfig.DIAG) {
                DiagLog.log("CharmCard", "tap step" + ev.step
                        + " ok=" + ev.ok + " detail=" + ev.detail);
            }
            // debug29：面板模式里点卡脚本失败（轮询没等到卡 card-timeout /
            // 点了卡没等到面板 panel-timeout / 兜底入口也没命中
            // no-named-entry）→ 回主线程回滚面板模式，别把页面卡在宽布局
            boolean tapFailed = !ev.ok
                    && ((ev.step == 1 && "card-timeout".equals(ev.detail))
                    || (ev.step == 4 && "panel-timeout".equals(ev.detail))
                    || (ev.step == 3 && "no-named-entry".equals(ev.detail)));
            if (!tapFailed) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (accountId != panelModeAccountId) return;
                if (panelModeWebView != null) exitPanelMode(panelModeWebView, "tap-failed");
            });
        }

        @JavascriptInterface
        public void onActivity(String json) {
            if (json == null || json.length() > 4096) return;
            CharmHarvestStore.ParsedActivity ev = CharmHarvestStore.parseActivityJson(json);
            if (ev == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (store.findById(accountId) == null) return;
                String evTid = MuseUrlHelper.threadId(ev.url);
                CharmHarvestStore.ParsedActivity prev =
                        threadActivityCache.put(accountId, evTid, ev);
                if (BuildConfig.DIAG && evTid != null && (prev == null
                        || prev.working != ev.working
                        || !prev.taskText.equals(ev.taskText)
                        || prev.nativeCard != ev.nativeCard
                        || prev.innerWidth != ev.innerWidth)) {
                    DiagLog.log("CharmCard", "activity acct=" + accountId
                            + " working=" + ev.working + " task=" + ev.taskText
                            + " native=" + ev.nativeCard + " iw=" + ev.innerWidth);
                }
                // debug29 面板开/关：状态翻转打一行 panel open/closed 日志
                // （prev 为空时只认 open 为翻转，免得每个旁聊首发都报 closed）
                boolean panelFlipped = prev == null
                        ? ev.panelOpen : prev.panelOpen != ev.panelOpen;
                if (BuildConfig.DIAG && evTid != null && panelFlipped) {
                    // debug31：open 行带页签检出与滚顶前后值，对账头部在不在
                    DiagLog.log("CharmCard", "panel " + (ev.panelOpen ? "open" : "closed")
                            + " acct=" + accountId
                            + " rect=" + ev.panelRectL + "," + ev.panelRectT
                            + " " + ev.panelRectW + "x" + ev.panelRectH
                            + (ev.panelOpen
                                    ? " tabs=" + ev.panelTabs
                                            + " tabRect=" + ev.panelTabL + "," + ev.panelTabT
                                            + " " + ev.panelTabW + "x" + ev.panelTabH
                                            + " scroll=" + ev.panelScrollBefore
                                            + "->" + ev.panelScrollAfter
                                    : ""));
                }
                // debug29 面板模式联动（仅当前账号的当前页）：面板打开 →
                // 取景放大；面板关闭 → 退出面板模式恢复布局。关闭只在
                // 本次模式里见过打开（panelSeenOpen）时才算数，防刚进入
                // 时探针的例行 closed 把模式误退（点卡脚本还在轮询找卡）
                if (accountId == panelModeAccountId && panelModeWebView != null
                        && panelModeWebView == currentWebView
                        && accountId == store.getCurrentId()) {
                    if (ev.panelOpen) {
                        applyPanelFraming(panelModeWebView, ev);
                    } else if (panelSeenOpen) {
                        exitPanelMode(panelModeWebView, "panel-closed");
                    }
                }
                if (accountId == store.getCurrentId()) refreshThreadStatusCard();
            });
        }
    }

    private final class MuseDownloadBridge {
        @JavascriptInterface
        public boolean isCancelled(String token) {
            WebDownloadSession session = activeWebDownloads.get(token);
            return session == null || session.cancelled;
        }

        /** 页面注入脚本回传：某 blob url 对应的 download 属性名（附件的真实文件名） */
        @JavascriptInterface
        public void noteSuggestedName(String url, String name) {
            noteBlobSuggestedName(url, name);
        }

        /** 面板滚动救援脚本回传：每次新打标一行（仅 DIAG 写 DiagLog，正式版静默） */
        @JavascriptInterface
        public void noteScrollRescue(String info) {
            if (BuildConfig.DIAG) {
                DiagLog.log("ScrollRescue", info == null ? "" : info);
            }
        }

        @JavascriptInterface
        public void onBegin(String token, String contentType, String contentDisposition,
                            long length, String suggestedName) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled) return;
            if (suggestedName != null && !suggestedName.trim().isEmpty()) {
                session.suggestedName = suggestedName.trim();
                noteBlobSuggestedName(session.url, suggestedName);
            }
            if (BuildConfig.DIAG) {
                // 记 fetch 实际回的头（入参原值），与 handleWebDownload 入口的 WebView 口径对照
                DiagLog.log("Download", "onBegin: url=" + describeUrlForDiag(session.url)
                        + " | ct=" + (contentType == null ? "(无)" : contentType)
                        + " | CD=" + truncateForDiag(contentDisposition, 200)
                        + " | len=" + length
                        + " | sug=" + (session.suggestedName == null ? "(无)" : session.suggestedName));
            }
            session.totalBytes = Math.max(0L, length);
            downloadExecutor.execute(() -> {
                if (session.cancelled || !activeWebDownloads.containsKey(token)) return;
                try {
                    String cd = (contentDisposition != null && !contentDisposition.isEmpty())
                            ? contentDisposition : session.contentDisposition;
                    String mime = (contentType != null && !contentType.isEmpty())
                            ? contentType : session.mimeType;
                    MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                            session.url, cd, mime, null, session.suggestedName);
                    session.displayName = dest.fileName;
                    session.pending = MediaDownloadHelper.openPendingDownload(
                            getApplicationContext(), dest, session.customTreeUri);
                    notifyDownloadProgressThrottled(session, true);
                } catch (Exception e) {
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "openPendingDownload failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onChunk(String token, String base64Chunk) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled || base64Chunk == null) return;
            downloadExecutor.execute(() -> {
                if (session.cancelled || session.pending == null) return;
                try {
                    byte[] bytes = Base64.decode(base64Chunk, Base64.DEFAULT);
                    session.pending.out.write(bytes);
                    session.downloadedBytes += bytes.length;
                    notifyDownloadProgressThrottled(session, false);
                } catch (Exception e) {
                    session.pending.abort();
                    session.pending = null;
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "write chunk failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onEnd(String token) {
            WebDownloadSession session = activeWebDownloads.remove(token);
            if (session == null || session.cancelled) return;
            downloadExecutor.execute(() -> {
                if (session.cancelled) {
                    if (session.pending != null) {
                        session.pending.abort();
                        session.pending = null;
                    }
                    return;
                }
                if (session.pending == null) return;
                try {
                    MediaDownloadHelper.SavedMedia saved = session.pending.commit();
                    session.pending = null;
                    runOnUiThread(() -> showDownloadSavedBanner(saved));
                } catch (Exception e) {
                    session.pending.abort();
                    session.pending = null;
                    Log.w("MuseDownload", "commit failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onFetchFailed(String token, String reason) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled) {
                activeWebDownloads.remove(token);
                return;
            }
            downloadExecutor.execute(() -> {
                if (session.pending != null) {
                    session.pending.abort();
                    session.pending = null;
                }
                if (session.cancelled) {
                    activeWebDownloads.remove(token);
                    return;
                }
                if (session.url.regionMatches(true, 0, "http://", 0, 7)
                        || session.url.regionMatches(true, 0, "https://", 0, 8)) {
                    Log.i("MuseDownload", "web fetch failed (" + reason + "), fallback to native HTTP");
                    fallbackNativeDownload(session);
                } else {
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "blob fetch failed: " + reason);
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }
    }

    /** 兜底路径：先原生带代理+Cookie 流式写入 MediaStore，失败再回退系统 DownloadManager（公共 Download/Muse/） */
    private void fallbackNativeDownload(WebDownloadSession session) {
        downloadExecutor.execute(() -> {
            if (session.cancelled) {
                activeWebDownloads.remove(session.token);
                return;
            }
            session.downloadedBytes = 0L;
            session.totalBytes = 0L;
            try {
                MediaDownloadHelper.SavedMedia saved = MediaDownloadHelper.downloadHttpToMediaStore(
                        getApplicationContext(),
                        session.url,
                        session.userAgent,
                        session.referer,
                        session.contentDisposition,
                        session.mimeType,
                        session.cookieManager,
                        session.proxy,
                        session.customTreeUri,
                        new MediaDownloadHelper.DownloadProgressListener() {
                            @Override
                            public void onProgress(long downloadedBytes, long totalBytes) {
                                session.downloadedBytes = downloadedBytes;
                                session.totalBytes = Math.max(0L, totalBytes);
                                notifyDownloadProgressThrottled(session, downloadedBytes == 0L);
                            }

                            @Override
                            public boolean isCancelled() {
                                return session.cancelled;
                            }
                        });
                activeWebDownloads.remove(session.token);
                runOnUiThread(() -> showDownloadSavedBanner(saved));
                return;
            } catch (MediaDownloadHelper.DownloadCancelledException cancelled) {
                activeWebDownloads.remove(session.token);
                return;
            } catch (Exception nativeErr) {
                Log.w("MuseDownload", "native HTTP fallback failed: " + nativeErr.getMessage());
            }

            activeWebDownloads.remove(session.token);
            if (session.cancelled) return;
            // 最终兜底：系统 DownloadManager 明确落盘到公共 Download/Muse/（绝不进私有隐藏缓存）
            runOnUiThread(() -> {
                if (session.token.equals(bannerDownloadToken)) {
                    bannerDownloadToken = null;
                    hideDownloadBannerAnimated();
                }
                enqueuePublicDownloadManager(session, session.cookieManager);
            });
        });
    }

    private void enqueuePublicDownloadManager(WebDownloadSession session, CookieManager cm) {
        try {
            MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                    session.url, session.contentDisposition, session.mimeType, null,
                    session.suggestedName);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(session.url));
            req.setTitle(dest.fileName);
            req.setDescription("Download/Muse/" + dest.fileName);
            req.setMimeType(dest.mimeType);
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, "Muse/" + dest.fileName);
            if (session.userAgent != null && !session.userAgent.isEmpty()) {
                req.addRequestHeader("User-Agent", session.userAgent);
            }
            if (session.referer != null && !session.referer.isEmpty()) {
                req.addRequestHeader("Referer", session.referer);
            }
            if (cm != null) {
                String cookies = cm.getCookie(session.url);
                if (cookies != null && !cookies.isEmpty()) {
                    req.addRequestHeader("Cookie", cookies);
                }
            }
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(req);
            toast(getString(R.string.toast_download_fallback_dm, dest.fileName));
        } catch (Exception e) {
            Log.w("MuseDownload", "DownloadManager fallback failed: " + e.getMessage());
            toast(getString(R.string.toast_download_failed));
        }
    }

    private void showDownloadProgressBanner(String token, String fileName,
                                            long downloadedBytes, long totalBytes) {
        if (isFinishing() || isDestroyed() || downloadBanner == null) return;
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        bannerDownloadToken = token;
        bannerShowsApkReady = false;
        Context tc = themedContext();
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        if (downloadBadge != null && downloadBadgeIcon != null) {
            downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_active));
            downloadBadgeIcon.setImageResource(R.drawable.ic_download);
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(blue));
        }
        String title;
        if (totalBytes > 0) {
            title = getString(R.string.download_title_active_ratio,
                    MediaDownloadHelper.formatBytes(downloadedBytes),
                    MediaDownloadHelper.formatBytes(totalBytes));
        } else if (downloadedBytes > 0) {
            title = getString(R.string.download_title_active_bytes,
                    MediaDownloadHelper.formatBytes(downloadedBytes));
        } else {
            title = getString(R.string.download_title_active);
        }
        if (textDownloadTitle != null) textDownloadTitle.setText(title);
        if (textDownloadSaved != null) {
            textDownloadSaved.setText(fileName != null ? fileName : "");
        }
        if (downloadProgressBar != null) {
            downloadProgressBar.setVisibility(View.VISIBLE);
            int pct = MediaDownloadHelper.computeProgressPercent(downloadedBytes, totalBytes);
            if (pct >= 0) {
                downloadProgressBar.setIndeterminate(false);
                downloadProgressBar.setProgress(pct, true);
            } else {
                downloadProgressBar.setIndeterminate(true);
            }
        }
        if (btnOpenDownload != null) {
            if (token != null) {
                btnOpenDownload.setVisibility(View.VISIBLE);
                btnOpenDownload.setText(R.string.btn_cancel);
                btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_muted));
                btnOpenDownload.setTextColor(btnGrayText);
            } else {
                btnOpenDownload.setVisibility(View.GONE);
            }
        }
        revealDownloadBannerAnimated();
    }

    private void showDownloadSavedBanner(MediaDownloadHelper.SavedMedia saved) {
        if (isFinishing() || isDestroyed() || saved == null) return;
        bannerDownloadToken = null;
        bannerShowsApkReady = false;
        lastSavedMedia = saved;
        Context tc = themedContext();
        String title;
        if (saved.customDirFallback) {
            title = getString(R.string.download_title_custom_fallback);
        } else if (!saved.usedCustomDir && (saved.destination.category == MediaDownloadHelper.Category.IMAGE
                || saved.destination.category == MediaDownloadHelper.Category.VIDEO)) {
            title = getString(R.string.download_title_saved_gallery);
        } else {
            title = getString(R.string.download_title_saved_file);
        }
        String subtitle = saved.destination.relativePath + "/" + saved.destination.fileName;

        if (downloadBanner != null && textDownloadSaved != null) {
            if (downloadBadge != null && downloadBadgeIcon != null) {
                downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_done));
                downloadBadgeIcon.setImageResource(R.drawable.ic_check);
                downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            }
            if (textDownloadTitle != null) textDownloadTitle.setText(title);
            textDownloadSaved.setText(subtitle);
            if (downloadProgressBar != null) {
                downloadProgressBar.setIndeterminate(false);
                downloadProgressBar.setVisibility(View.GONE);
            }
            if (btnOpenDownload != null) {
                btnOpenDownload.setVisibility(View.VISIBLE);
                btnOpenDownload.setText(R.string.btn_open_download);
                btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_primary));
                btnOpenDownload.setTextColor(Color.WHITE);
            }
            revealDownloadBannerAnimated();
            mainHandler.removeCallbacks(hideDownloadBannerRunnable);
            mainHandler.postDelayed(hideDownloadBannerRunnable, 6000);
        } else {
            Toast.makeText(this, title + " · " + subtitle, Toast.LENGTH_LONG).show();
        }
    }

    private void revealDownloadBannerAnimated() {
        if (downloadBanner == null) return;
        downloadBanner.animate().cancel();
        if (downloadBanner.getVisibility() != View.VISIBLE) {
            downloadBanner.setAlpha(0f);
            downloadBanner.setTranslationY(-dp(10));
            downloadBanner.setVisibility(View.VISIBLE);
            downloadBanner.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180)
                    .start();
        } else {
            downloadBanner.setAlpha(1f);
            downloadBanner.setTranslationY(0f);
        }
    }

    private void hideDownloadBannerAnimated() {
        if (downloadBanner == null || downloadBanner.getVisibility() != View.VISIBLE) return;
        downloadBanner.animate().cancel();
        downloadBanner.animate()
                .alpha(0f)
                .translationY(-dp(10))
                .setDuration(160)
                .withEndAction(() -> {
                    if (downloadBanner != null) {
                        downloadBanner.setVisibility(View.GONE);
                        downloadBanner.setAlpha(1f);
                        downloadBanner.setTranslationY(0f);
                    }
                })
                .start();
    }

    private void openLastDownloadedMedia() {
        MediaDownloadHelper.SavedMedia saved = lastSavedMedia;
        if (saved == null) return;
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        hideDownloadBannerAnimated();
        try {
            Intent viewIntent = new Intent(Intent.ACTION_VIEW);
            viewIntent.setDataAndType(saved.uri, saved.destination.mimeType);
            viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(viewIntent);
        } catch (Exception e) {
            toast(getString(R.string.toast_cannot_open_file, saved.destination.relativePath));
        }
    }

    // ---------- 顶部加载进度条 / 视频真全屏 / 长按图片与链接操作面板 ----------

    private void updatePageLoadProgress(int progress) {
        if (webLoadProgress == null) return;
        if (progress <= 0 || progress >= 100) {
            if (webLoadProgress.getVisibility() == View.VISIBLE) {
                webLoadProgress.setProgress(100, true);
                webLoadProgress.animate().cancel();
                webLoadProgress.animate()
                        .alpha(0f)
                        .setDuration(200)
                        .withEndAction(() -> {
                            if (webLoadProgress != null) {
                                webLoadProgress.setVisibility(View.GONE);
                                webLoadProgress.setProgress(0);
                                webLoadProgress.setAlpha(1f);
                            }
                        })
                        .start();
            }
            return;
        }
        webLoadProgress.animate().cancel();
        webLoadProgress.setAlpha(1f);
        if (webLoadProgress.getVisibility() != View.VISIBLE) {
            webLoadProgress.setVisibility(View.VISIBLE);
        }
        webLoadProgress.setProgress(Math.max(8, progress), true);
    }

    private void resetPageLoadProgress() {
        if (webLoadProgress == null) return;
        webLoadProgress.animate().cancel();
        webLoadProgress.setVisibility(View.GONE);
        webLoadProgress.setProgress(0);
        webLoadProgress.setAlpha(1f);
    }

    private void enterCustomFullscreenVideo(View view, WebChromeClient.CustomViewCallback callback) {
        if (view == null || fullscreenVideoContainer == null) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }
        if (customFullscreenView != null) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }
        customFullscreenView = view;
        customViewCallback = callback;
        fullscreenVideoContainer.removeAllViews();
        fullscreenVideoContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fullscreenVideoContainer.setVisibility(View.VISIBLE);
        fullscreenVideoContainer.setKeepScreenOn(true);
        setSystemBarsVisible(false);
    }

    private void exitCustomFullscreenVideo() {
        if (customFullscreenView == null) return;
        View view = customFullscreenView;
        WebChromeClient.CustomViewCallback cb = customViewCallback;
        customFullscreenView = null;
        customViewCallback = null;
        if (fullscreenVideoContainer != null) {
            fullscreenVideoContainer.removeView(view);
            fullscreenVideoContainer.setVisibility(View.GONE);
            fullscreenVideoContainer.setKeepScreenOn(false);
        }
        setSystemBarsVisible(true);
        if (cb != null) {
            try {
                cb.onCustomViewHidden();
            } catch (Exception ignored) {
            }
        }
    }

    private void setSystemBarsVisible(boolean visible) {
        Window window = getWindow();
        if (window == null) return;
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller == null) return;
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private boolean handleWebLongClick(WebView view, long accountId) {
        if (view == null || isFinishing() || isDestroyed()) return false;
        WebView.HitTestResult hit = view.getHitTestResult();
        if (hit == null) return false;
        int type = hit.getType();
        String extra = hit.getExtra();
        if (type == WebView.HitTestResult.IMAGE_TYPE) {
            if (extra == null || extra.trim().isEmpty()) return false;
            showWebContextMenu(view, accountId, extra.trim(), null);
            return true;
        }
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
            if (extra == null || extra.trim().isEmpty()) return false;
            showWebContextMenu(view, accountId, null, extra.trim());
            return true;
        }
        if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            final String fallbackImg = extra != null ? extra.trim() : null;
            Message msg = Message.obtain(new Handler(Looper.getMainLooper()) {
                @Override
                public void handleMessage(@NonNull Message m) {
                    Bundle data = m.getData();
                    String href = data != null ? data.getString("url") : null;
                    String src = data != null ? data.getString("src") : null;
                    String imgUrl = (src != null && !src.trim().isEmpty()) ? src.trim() : fallbackImg;
                    String linkUrl = (href != null && !href.trim().isEmpty()) ? href.trim() : null;
                    if (imgUrl != null || linkUrl != null) {
                        showWebContextMenu(view, accountId, imgUrl, linkUrl);
                    }
                }
            });
            view.requestFocusNodeHref(msg);
            return true;
        }
        return false;
    }

    private void showWebContextMenu(WebView view, long accountId, String imageUrl, String linkUrl) {
        if (isFinishing() || isDestroyed()) return;
        if (activeContextDialog != null) {
            try {
                activeContextDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeContextDialog = null;
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_web_context_menu, null);
        TextView badge = content.findViewById(R.id.sheetBadge);
        TextView subtitle = content.findViewById(R.id.sheetSubtitle);
        LinearLayout actionsCard = content.findViewById(R.id.sheetActionsCard);
        TextView cancelBtn = content.findViewById(R.id.sheetCancel);

        boolean hasImage = imageUrl != null && !imageUrl.isEmpty();
        boolean hasLink = linkUrl != null && !linkUrl.isEmpty();
        badge.setText(hasImage ? R.string.sheet_badge_image : R.string.sheet_badge_link);
        String previewUrl = hasImage ? imageUrl : linkUrl;
        if (previewUrl != null && previewUrl.regionMatches(true, 0, "data:", 0, 5)) {
            subtitle.setText("data:image/...");
        } else {
            subtitle.setText(previewUrl != null ? previewUrl : "");
        }

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);

        int blue = ContextCompat.getColor(tc, R.color.blue);
        int iconColor = ContextCompat.getColor(tc, R.color.icon_primary);
        int textColor = ContextCompat.getColor(tc, R.color.text_primary);
        int lineColor = ContextCompat.getColor(tc, R.color.line);

        List<View> rows = new ArrayList<>();
        if (hasImage) {
            rows.add(makeSheetActionRow(tc, R.drawable.ic_download, blue,
                    getString(R.string.sheet_action_save_image), textColor, true, v -> {
                        dialog.dismiss();
                        String ua = view.getSettings() != null ? view.getSettings().getUserAgentString() : null;
                        handleWebDownload(view, accountId, imageUrl, ua, null, "image/*");
                    }));
            rows.add(makeSheetActionRow(tc, R.drawable.ic_copy, iconColor,
                    getString(R.string.sheet_action_copy_image_url), textColor, false, v -> {
                        dialog.dismiss();
                        copyTextToClipboard(imageUrl);
                    }));
        }
        if (hasLink) {
            rows.add(makeSheetActionRow(tc, R.drawable.ic_copy, iconColor,
                    getString(R.string.sheet_action_copy_link), textColor, false, v -> {
                        dialog.dismiss();
                        copyTextToClipboard(linkUrl);
                    }));
            if (linkUrl.regionMatches(true, 0, "http://", 0, 7)
                    || linkUrl.regionMatches(true, 0, "https://", 0, 8)) {
                rows.add(makeSheetActionRow(tc, R.drawable.ic_open_external, iconColor,
                        getString(R.string.sheet_action_open_external), textColor, false, v -> {
                            dialog.dismiss();
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(linkUrl)));
                            } catch (Exception ignored) {
                            }
                        }));
            }
        }

        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                View divider = new View(tc);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
                dlp.leftMargin = dp(48);
                dlp.rightMargin = dp(14);
                divider.setLayoutParams(dlp);
                divider.setBackgroundColor(lineColor);
                actionsCard.addView(divider);
            }
            actionsCard.addView(rows.get(i));
        }

        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> {
            if (activeContextDialog == dialog) activeContextDialog = null;
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        activeContextDialog = dialog;
        dialog.show();
    }

    private View makeSheetActionRow(Context tc, int iconRes, int iconTint, String label,
                                    int textColor, boolean bold, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(tc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(onClick);

        ImageView iv = new ImageView(tc);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(20), dp(20));
        iv.setLayoutParams(ilp);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(iconTint));
        row.addView(iv);

        TextView tv = new TextView(tc);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        tv.setLayoutParams(tlp);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(14.5f);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(tv);
        return row;
    }

    private void copyTextToClipboard(String text) {
        if (text == null || text.isEmpty()) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Muse", text));
                toast(getString(R.string.toast_copied));
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- 应用内在线检查更新与一键安装（方案 A） ----------

    private void refreshUpdateCardUi() {
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        if (updateBadgeDot != null) {
            updateBadgeDot.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_update_dot));
            updateBadgeDot.setVisibility(availableUpdate != null ? View.VISIBLE : View.GONE);
        }
        if (updateVersionSub != null) {
            updateVersionSub.setText("v" + BuildConfig.VERSION_NAME);
            updateVersionSub.setTextColor(textMuted);
        }
        if (updateCard == null) return;
        updateCard.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        if (updateCardTitle != null) updateCardTitle.setTextColor(textPrimary);
        if (updateVersionSub != null) {
            if (availableUpdate != null) {
                updateVersionSub.setText(getString(R.string.drawer_update_available, availableUpdate.versionName));
                updateVersionSub.setTextColor(blue);
            } else {
                updateVersionSub.setText(getString(R.string.drawer_update_current, BuildConfig.VERSION_NAME));
                updateVersionSub.setTextColor(textMuted);
            }
        }
        if (btnCheckUpdate != null) {
            if (checkingUpdate) {
                btnCheckUpdate.setText(R.string.drawer_update_checking);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                btnCheckUpdate.setTextColor(textMuted);
                btnCheckUpdate.setEnabled(false);
            } else if (availableUpdate != null) {
                btnCheckUpdate.setText(R.string.drawer_update_go);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn_ok));
                btnCheckUpdate.setTextColor(Color.WHITE);
                btnCheckUpdate.setEnabled(true);
            } else {
                btnCheckUpdate.setText(R.string.drawer_update_check);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                btnCheckUpdate.setTextColor(btnGrayText);
                btnCheckUpdate.setEnabled(true);
            }
        }
    }

    /** 更新流量（检查 + 下载 APK）专用的代理：只认全局设置里的「更新专用代理」，与账号代理解耦 */
    private String updateProxy() {
        return AppUpdateHelper.resolveUpdateProxy(store != null ? store.getUpdateProxy() : "");
    }

    private void checkForUpdates(boolean userInitiated) {
        if (checkingUpdate || isFinishing() || isDestroyed()) return;
        checkingUpdate = true;
        refreshUpdateCardUi();
        final String proxy = updateProxy();
        downloadExecutor.execute(() -> {
            try {
                AppUpdateHelper.ReleaseInfo info = AppUpdateHelper.fetchLatestRelease(proxy);
                if (store != null) store.setLastUpdateCheckAt(System.currentTimeMillis());
                boolean newer = AppUpdateHelper.isNewerVersion(info.versionName, BuildConfig.VERSION_NAME);
                runOnUiThread(() -> {
                    checkingUpdate = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (newer) {
                        availableUpdate = info;
                        refreshUpdateCardUi();
                        String skipped = store != null ? store.getSkippedUpdateTag() : "";
                        // 自动弹窗：被「跳过此版本」的永不弹；被关掉过的同版本 24 小时内不重复弹
                        boolean autoPrompt = !info.tagName.equalsIgnoreCase(skipped)
                                && AppUpdateHelper.shouldAutoPrompt(info.tagName,
                                        store != null ? store.getUpdatePopupMutedTag() : "",
                                        store != null ? store.getUpdatePopupMutedUntil() : 0L,
                                        System.currentTimeMillis());
                        if (userInitiated || autoPrompt) {
                            showUpdateDialog(info);
                        }
                    } else {
                        availableUpdate = null;
                        refreshUpdateCardUi();
                        if (userInitiated) {
                            toast(getString(R.string.toast_update_latest, BuildConfig.VERSION_NAME));
                        }
                    }
                });
            } catch (Exception e) {
                Log.w("MuseUpdate", "check update failed: " + e.getMessage());
                runOnUiThread(() -> {
                    checkingUpdate = false;
                    refreshUpdateCardUi();
                    if (userInitiated && !isFinishing() && !isDestroyed()) {
                        toast(getString(R.string.toast_update_check_failed));
                    }
                });
            }
        });
    }

    private void showUpdateDialog(AppUpdateHelper.ReleaseInfo info) {
        if (info == null || isFinishing() || isDestroyed()) return;
        if (activeUpdateDialog != null) {
            try {
                activeUpdateDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeUpdateDialog = null;
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_app_update, null);
        TextView verBadge = content.findViewById(R.id.updateDialogVersion);
        TextView notesView = content.findViewById(R.id.updateDialogNotes);
        View notesScroll = content.findViewById(R.id.updateDialogNotesScroll);
        TextView btnNow = content.findViewById(R.id.btnUpdateNow);
        TextView btnLater = content.findViewById(R.id.btnUpdateLater);
        TextView btnSkip = content.findViewById(R.id.btnUpdateSkip);
        TextView btnBrowser = content.findViewById(R.id.btnUpdateBrowser);

        if (info.apkSizeBytes > 0) {
            verBadge.setText(getString(R.string.update_dialog_version_size_fmt,
                    BuildConfig.VERSION_NAME, info.versionName,
                    MediaDownloadHelper.formatBytes(info.apkSizeBytes)));
        } else {
            verBadge.setText(getString(R.string.update_dialog_version_fmt,
                    BuildConfig.VERSION_NAME, info.versionName));
        }
        String notes = (info.notes != null && !info.notes.isEmpty())
                ? info.notes : getString(R.string.update_notes_default);
        notesView.setText(notes);
        // 限制更新日志卡片最大高度，确保小屏不溢出
        notesView.post(() -> {
            int maxH = dp(210);
            if (notesScroll.getHeight() > maxH) {
                ViewGroup.LayoutParams lp = notesScroll.getLayoutParams();
                lp.height = maxH;
                notesScroll.setLayoutParams(lp);
            }
        });

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);

        final boolean[] updateChosen = {false};
        btnNow.setOnClickListener(v -> {
            updateChosen[0] = true;
            dialog.dismiss();
            if (drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent)) {
                drawerLayout.closeDrawer(drawerContent);
            }
            startApkUpdateDownload(info);
        });
        btnLater.setOnClickListener(v -> dialog.dismiss());
        btnSkip.setOnClickListener(v -> {
            if (store != null) store.setSkippedUpdateTag(info.tagName);
            dialog.dismiss();
        });
        btnBrowser.setOnClickListener(v -> {
            dialog.dismiss();
            openExternalUrl(info.htmlUrl);
        });
        dialog.setOnDismissListener(d -> {
            if (activeUpdateDialog == dialog) activeUpdateDialog = null;
            // 没选「立即更新」就关掉弹窗：同一版本 24 小时内不再自动弹（手动检查不受影响）
            if (!updateChosen[0] && store != null) {
                store.setUpdatePopupMuted(info.tagName,
                        System.currentTimeMillis() + AppUpdateHelper.POPUP_MUTE_MS);
            }
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            int screenW = getResources().getDisplayMetrics().widthPixels;
            lp.width = Math.min(dp(336), Math.max(dp(260), screenW - dp(40)));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.48f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        activeUpdateDialog = dialog;
        dialog.show();
    }

    private void startApkUpdateDownload(AppUpdateHelper.ReleaseInfo info) {
        if (info == null) return;
        if (info.apkUrl == null || info.apkUrl.isEmpty()) {
            toast(getString(R.string.toast_update_no_apk));
            openExternalUrl(info.htmlUrl);
            return;
        }
        if (activeUpdateCancelFlag != null) {
            activeUpdateCancelFlag.set(true);
        }
        final AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeUpdateCancelFlag = cancelFlag;
        final String fileName = (info.apkName != null && !info.apkName.isEmpty())
                ? info.apkName : ("muse-launcher-" + info.tagName + ".apk");
        final File destFile = new File(new File(getCacheDir(), "updates"), fileName);
        final String proxy = updateProxy();
        final long[] lastUiAt = {0L};

        showDownloadProgressBanner(UPDATE_DOWNLOAD_TOKEN, fileName, 0L, info.apkSizeBytes);
        downloadExecutor.execute(() -> {
            try {
                File apk = AppUpdateHelper.downloadApkToFile(
                        info.apkUrl, destFile, proxy,
                        new MediaDownloadHelper.DownloadProgressListener() {
                            @Override
                            public void onProgress(long downloadedBytes, long totalBytes) {
                                if (cancelFlag.get()) return;
                                long now = SystemClock.uptimeMillis();
                                if (downloadedBytes > 0 && (now - lastUiAt[0]) < 150L) return;
                                lastUiAt[0] = now;
                                long displayTotal = totalBytes > 0 ? totalBytes : info.apkSizeBytes;
                                runOnUiThread(() -> {
                                    if (!cancelFlag.get() && UPDATE_DOWNLOAD_TOKEN.equals(bannerDownloadToken)) {
                                        showDownloadProgressBanner(
                                                UPDATE_DOWNLOAD_TOKEN, fileName, downloadedBytes, displayTotal);
                                    }
                                });
                            }

                            @Override
                            public boolean isCancelled() {
                                return cancelFlag.get();
                            }
                        });
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                    if (cancelFlag.get() || isFinishing() || isDestroyed()) return;
                    pendingInstallApk = apk;
                    showUpdateReadyBanner(apk);
                    requestInstallApk(apk);
                });
            } catch (MediaDownloadHelper.DownloadCancelledException ignored) {
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                });
            } catch (Exception e) {
                Log.w("MuseUpdate", "APK download failed: " + e.getMessage());
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                    if (UPDATE_DOWNLOAD_TOKEN.equals(bannerDownloadToken)) {
                        bannerDownloadToken = null;
                        bannerShowsApkReady = false;
                        hideDownloadBannerAnimated();
                    }
                    if (!isFinishing() && !isDestroyed()) {
                        toast(getString(R.string.toast_update_download_failed));
                    }
                });
            }
        });
    }

    private void showUpdateReadyBanner(File apkFile) {
        if (isFinishing() || isDestroyed() || downloadBanner == null || apkFile == null) return;
        bannerDownloadToken = null;
        bannerShowsApkReady = true;
        Context tc = themedContext();
        if (downloadBadge != null && downloadBadgeIcon != null) {
            downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_done));
            downloadBadgeIcon.setImageResource(R.drawable.ic_check);
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        }
        if (textDownloadTitle != null) textDownloadTitle.setText(R.string.update_banner_ready);
        if (textDownloadSaved != null) textDownloadSaved.setText(apkFile.getName());
        if (downloadProgressBar != null) {
            downloadProgressBar.setIndeterminate(false);
            downloadProgressBar.setVisibility(View.GONE);
        }
        if (btnOpenDownload != null) {
            btnOpenDownload.setVisibility(View.VISIBLE);
            btnOpenDownload.setText(R.string.update_btn_install);
            btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_primary));
            btnOpenDownload.setTextColor(Color.WHITE);
        }
        revealDownloadBannerAnimated();
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        mainHandler.postDelayed(hideDownloadBannerRunnable, 8000);
    }

    private void requestInstallApk(File apkFile) {
        if (apkFile == null || !apkFile.exists() || isFinishing() || isDestroyed()) return;
        pendingInstallApk = apkFile;
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast(getString(R.string.toast_update_install_permission));
            try {
                Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                installPermissionLauncher.launch(permIntent);
            } catch (Exception e) {
                toast(getString(R.string.toast_update_install_failed));
            }
            return;
        }
        launchApkInstaller(apkFile);
    }

    private void launchApkInstaller(File apkFile) {
        if (apkFile == null || !apkFile.exists()) return;
        try {
            Uri uri = FileProvider.getUriForFile(
                    this, BuildConfig.APPLICATION_ID + ".fileprovider", apkFile);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(install);
        } catch (Exception e) {
            Log.w("MuseUpdate", "launch installer failed: " + e.getMessage());
            toast(getString(R.string.toast_update_install_failed));
        }
    }

    private void openExternalUrl(String url) {
        if (url == null || url.trim().isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onBackPressed() {
        if (customFullscreenView != null) {
            exitCustomFullscreenVideo();
        } else if (panelModeWebView != null && panelModeWebView == currentWebView) {
            // debug29：面板模式下返回键优先关面板（页面自关→探针报
            // closed 退出；关不掉有兜底延时退出），不走 WebView 后退
            onPanelModeBackPressed();
        } else if (drawerLayout == null) {
            finish();
        } else if (drawerPeek) {
            // 临时浮现态按返回只关抽屉（关后由 DrawerListener 重新锁定、自动再隐藏），不固定侧栏
            drawerLayout.closeDrawer(drawerContent);
        } else if (fullscreen) {
            exitFullscreen();
        } else if (drawerLayout.isDrawerOpen(drawerContent)) {
            drawerLayout.closeDrawer(drawerContent);
        } else if (currentWebView != null && currentWebView.canGoBack()) {
            currentWebView.goBack();
        } else {
            moveTaskToBack(true);
        }
    }

    // ---------- 账号操作 ----------

    private void openConfig(long id) {
        openConfig(id, null, false, false);
    }

    private void openConfig(long id, String proxyPreset, boolean autoTest, boolean autoSave) {
        Intent i = new Intent(this, AccountConfigActivity.class);
        i.putExtra("account_id", id);
        if (proxyPreset != null) {
            i.putExtra("proxy_preset", proxyPreset);
            i.putExtra("proxy_autotest", autoTest);
            i.putExtra("proxy_save", autoSave);
        }
        startActivityForResult(i, REQ_CONFIG);
    }

    private void addAccount() {
        // 新环境继承当前账号的代理：国内直连 muse.ai 不通，空代理的新环境必然卡在加载（问题 2）
        Account prev = store.findById(store.getCurrentId());
        Account a = prev != null ? store.addDefaultInheriting(prev) : store.addDefault();
        editId = -1;
        confirmDelId = -1;
        switchTo(a.id, true);
        toast(getString(R.string.toast_created, a.name));
        NasSync.requestDelayed(syncHost);
    }

    private boolean switchTo(long id, boolean animate) {
        Account a = store.findById(id);
        if (a == null) return false;
        // 安全模式：单账号，默认 Profile 不隔离，切号会串登录态，直接拦住。
        if (safeMode) {
            Long cur = store.getCurrentId();
            if (cur != null && cur >= 0 && id != cur.longValue()) {
                toast(getString(R.string.safe_mode_toast_switch_blocked));
                return false;
            }
        }
        Account previous = store.findById(store.getCurrentId());
        // 先按网络感知的回退规则同步应用生效代理（不等待探测），随后异步探测定案
        ProxyResolver.Result initial = ProxyHelper.networkAwareFallback(a);
        a.effectiveProxy = initial.proxy;
        a.effectiveSource = initial.source;
        ProxyHelper.apply(initial.proxy);
        WebView target = getOrCreateWebView(a);
        if (target == null) {
            ProxyHelper.apply(previous != null
                    ? ProxyHelper.networkAwareFallback(previous).proxy : "");
            return false;
        }
        // 目标准备成功后才发布选中账号，避免失败时画面/代理/账号互相错位。
        store.setCurrent(id);
        renderAccounts();
        if (currentWebView != null && currentWebView != target
                && (previous == null || !shouldKeepInactiveWebViewAlive(previous.id))) {
            currentWebView.onPause();
        }

        target.setVisibility(View.VISIBLE);
        target.onResume();
        currentWebView = target;
        // debug29 面板模式：切到别的账号先退出旧页的面板模式（恢复其
        // 布局与取景变换），不把宽布局带过号；切回原账号时它已是常态
        if (panelModeWebView != null && panelModeWebView != target) {
            exitPanelMode(panelModeWebView, "account-switch");
        }
        // debug25 旁聊宽布局：切号后按目标页当前 URL 校正（debug29 起
        // want 只认面板模式，此处仅作状态兜底校正）
        updateWideLayout(target, a.id, target.getUrl());
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            if (en.getValue() != target) {
                en.getValue().setVisibility(
                        shouldKeepInactiveWebViewAlive(en.getKey()) ? View.INVISIBLE : View.GONE);
            }
        }
        // M4: LRU 驱逐超出上限的旧账号页面（Profile 数据保留，仅页面状态丢弃）
        boolean markedEvicted = false;
        for (long evictedId : webViews.touchAndEvict(a.id, target)) {
            WebView old = webViews.remove(evictedId);
            if (old != null) {
                webLoaded.remove((int) evictedId);
                destroyWebView(old);
                Log.i("MuseWebview", "lru evict id=" + evictedId);
            }
            if (taskBoardEnabled && taskBoard.hasRunningTask(evictedId)) {
                taskBoard.markEvicted(evictedId);
                markedEvicted = true;
            }
        }
        if (markedEvicted) renderTaskBoard();

        // 目标页面若处于错误态：自动重新加载，避免停留在无法恢复的错误页（问题 1）
        if (webErrored.get((int) a.id, false)) {
            webErrored.put((int) a.id, false);
            loadStartAt.put((int) a.id, SystemClock.uptimeMillis());
            Log.i("MusePerf", "load reload-on-switch id=" + a.id);
            target.reload();
        }
        hideErrorOverlay();
        resetPageLoadProgress();
        updateBackToMuseButton();
        refreshBackgroundLayer();

        if (animate) showSplashFor(a);
        drawerLayout.closeDrawer(drawerContent);
        // 切号定案：Auto 模式下探测家里代理可达性，结果可能二次切换生效代理
        resolveCurrentAccountProxy();
        refreshThreadStatusCard();
        return true;
    }

    private void commitRename(long id) {
        Account a = store.findById(id);
        editId = -1;
        if (a == null) {
            renderAccounts();
            return;
        }
        String name = renameInput != null ? renameInput.getText().toString().trim() : "";
        if (name.length() > 16) name = name.substring(0, 16);
        if (name.isEmpty() || name.equals(a.name)) {
            renderAccounts();
            return;
        }
        if (!store.rename(id, name)) {
            renderAccounts();
            toast(getString(R.string.toast_config_save_failed));
            return;
        }
        // 已固定的桌面快捷方式同步新名称（图标不变，仅刷新 label）
        ShortcutsHelper.refresh(this, a, null);
        renderAccounts();
        toast(getString(R.string.toast_renamed, name));
        NasSync.requestDelayed(syncHost);
    }

    private void deleteAccount(long id) {
        Account a = store.findById(id);
        if (a == null) return;
        if (!store.remove(id)) {
            toast(getString(R.string.toast_config_save_failed));
            return;
        }
        // 同步启用时登记墓碑，让这次删除能传播到对端（须在账号对象还可读时登记）
        NasSync.recordDeletion(store, a);
        try {
            Profile p = profileStore.getProfile(profileName(id));
            if (p != null) {
                p.getCookieManager().removeAllCookies(null);
                p.getCookieManager().flush();
                p.getWebStorage().deleteAllData();
            }
            profileStore.deleteProfile(profileName(id));
        } catch (Exception ignored) {
        }
        // 销毁该账号的 WebView 实例
        WebView wv = webViews.remove(id);
        if (wv != null) {
            if (wv == currentWebView) currentWebView = null;
            webLoaded.remove((int) id);
            destroyWebView(wv);
        }
        // 同步清理：头像图片文件 + 背景图文件 + 桌面上残留的快捷方式（置灰失效）
        AvatarStore.clear(this, id);
        BackgroundStore.clear(this, id);
        ShortcutsHelper.disable(this, id);
        editId = -1;
        confirmDelId = -1;
        probeActiveAccounts.remove(id);
        taskBoard.removeByAccount(id);
        renderTaskBoard();
        renderAccounts();
        toast(getString(R.string.toast_deleted));
        NasSync.requestDelayed(syncHost);
        long cur = store.getCurrentId();
        if (cur >= 0) switchTo(cur, true);
        else updateBackToMuseButton();
    }

    private void refreshLogged(boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && lastLoggedProbeAt > 0
                && (now - lastLoggedProbeAt) < ResourcePolicy.LOGGED_PROBE_THROTTLE_MS) {
            return;
        }
        if (!probeRunning.compareAndSet(false, true)) {
            probeDirty.set(true); // 已有一轮在跑，结束后补一轮
            return;
        }
        lastLoggedProbeAt = now;
        probeQueue = new ArrayList<>(store.all());
        probeIndex = 0;
        probeChanged = false;
        probeStep();
    }

    private void probeStep() {
        if (probeQueue == null || probeIndex >= probeQueue.size()) {
            if (probeChanged && editId == -1 && confirmDelId == -1) renderAccounts();
            probeQueue = null;
            probeRunning.set(false);
            probeChanged = false;
            if (probeDirty.compareAndSet(true, false)) refreshLogged(true);
            return;
        }
        int end = Math.min(probeIndex + PROBE_CHUNK, probeQueue.size());
        for (int i = probeIndex; i < end; i++) {
            Account a = probeQueue.get(i);
            try {
                Profile p = profileStore.getProfile(profileName(a.id));
                // 不能用 hasCookies()：匿名访问也会落下 Cloudflare/Meta 埋点 cookie，一律误判已登录。
                // 只认 muse.ai 的登录会话 cookie hatch_sess。
                String cookies = p != null
                        ? p.getCookieManager().getCookie("https://muse.ai/") : null;
                boolean logged = cookies != null && cookies.contains(AUTH_COOKIE_MARKER);
                if (logged != a.logged) {
                    a.logged = logged;
                    probeChanged = true;
                }
            } catch (Exception ignored) {
            }
        }
        probeIndex = end;
        mainHandler.postDelayed(probeStep, 16); // 让出一帧再继续下一块
    }

    private String profileName(long id) {
        return "acct_" + id;
    }

    // ---------- 渲染 ----------

    private void renderAccounts() {
        if (railAvatars == null || accountList == null) return;
        // 列表整体重建会让正在拖动的行脱离层级：直接作废拖动态，避免状态悬挂
        if (draggingAccount) {
            draggingAccount = false;
            dragRow = null;
            dragStartIndex = -1;
            dragTargetIndex = -1;
        }
        Context tc = themedContext();
        railAvatars.removeAllViews();
        accountList.removeAllViews();
        String q = query();
        int shown = 0;
        for (Account a : store.all()) {
            if (!matches(a, q)) continue;
            shown++;
            railAvatars.addView(makeRailAvatar(tc, a));
            accountList.addView(makeDrawerRow(tc, a));
        }
        accCount.setText(getString(R.string.accounts_count_fmt, store.all().size()));
        emptyState.setVisibility(store.all().isEmpty() ? View.VISIBLE : View.GONE);
        drawerEmpty.setVisibility(!q.isEmpty() && shown == 0 ? View.VISIBLE : View.GONE);
        updateBackToMuseButton();
    }

    // ---------- 侧边栏待确认请求（检测轮询 / 徽标 / 浮层确认） ----------

    private void startPendingPolling() {
        if (pendingPollActive) return;
        pendingPollActive = true;
        mainHandler.post(pendingPollRunnable);
    }

    private void stopPendingPolling() {
        pendingPollActive = false;
        mainHandler.removeCallbacks(pendingPollRunnable);
    }

    /** 一轮检测：只探已登录且 WebView 已加载完成的账号；未登录/未加载直接清徽标并跳过 */
    private void pollPendingRequests() {
        if (store == null) return;
        Set<Long> aliveIds = new HashSet<>();
        for (Account a : store.all()) {
            aliveIds.add(a.id);
            WebView wv = webViews.get(a.id);
            boolean ready = a.logged && wv != null
                    && Boolean.TRUE.equals(webLoaded.get((int) a.id));
            if (!ready) {
                if (pendingByAccount.remove(a.id) != null) renderAccountsIfIdle();
                continue;
            }
            detectPendingFor(a.id, wv);
        }
        // 清理已删除账号的残留状态
        if (pendingByAccount.keySet().retainAll(aliveIds)) renderAccountsIfIdle();
    }

    private void detectPendingFor(final long accountId, WebView wv) {
        String url;
        try {
            url = wv.getUrl();
        } catch (Exception ignored) {
            return;
        }
        // 不在 muse.ai 页面（空白页/外部页）时跳过本轮，保留上轮结果防闪烁
        if (url == null || !url.contains("muse.ai")) return;
        try {
            wv.evaluateJavascript(PendingRequestDetector.buildDetectScript(), value -> {
                List<PendingRequestDetector.PendingRequest> found =
                        PendingRequestDetector.parseResult(value);
                List<PendingRequestDetector.PendingRequest> old = pendingByAccount.get(accountId);
                if (found.isEmpty() && old == null) return;
                if (found.equals(old)) return;
                if (found.isEmpty()) {
                    pendingByAccount.remove(accountId);
                } else {
                    pendingByAccount.put(accountId, found);
                }
                renderAccountsIfIdle();
            });
        } catch (Exception ignored) {
            // 检测异常（页面销毁中途等）不影响主流程，下一轮重试
        }
    }

    /** 检测结果变化后刷新账号列表；用户正在重命名/删除确认/拖动排序时不打断（与登录态探测同一口径） */
    private void renderAccountsIfIdle() {
        if (editId == -1 && confirmDelId == -1 && !draggingAccount) renderAccounts();
    }

    /** 抽屉行上的待确认 pill 徽标（点击打开浮层，不触发整行切号） */
    private View makePendingBadge(Context tc, final Account a, int count) {
        TextView badge = new TextView(this);
        badge.setText(getString(R.string.pending_badge_fmt, count));
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(11f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pending_badge));
        badge.setPadding(dp(9), dp(4), dp(9), dp(4));
        badge.setContentDescription(getString(R.string.pending_cd_fmt, a.name, count));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        badge.setLayoutParams(lp);
        badge.setOnClickListener(v -> showPendingRequests(a.id));
        return badge;
    }

    /** rail 头像右上角的待确认计数气泡（点击打开浮层，不触发切号） */
    private View makeRailPendingBadge(Context tc, final Account a, int count) {
        TextView badge = new TextView(this);
        badge.setText(String.valueOf(count));
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(10.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pending_badge));
        badge.setContentDescription(getString(R.string.pending_cd_fmt, a.name, count));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(19), dp(19),
                Gravity.TOP | Gravity.END);
        lp.rightMargin = dp(1);
        lp.topMargin = dp(1);
        badge.setLayoutParams(lp);
        badge.setOnClickListener(v -> showPendingRequests(a.id));
        return badge;
    }

    /** 待确认浮层：列出该账号全部待确认请求的问题与选项，点选项即在该账号页面里点对应按钮 */
    private void showPendingRequests(final long accountId) {
        Account a = store.findById(accountId);
        List<PendingRequestDetector.PendingRequest> list = pendingByAccount.get(accountId);
        if (a == null || list == null || list.isEmpty()) {
            renderAccountsIfIdle();
            return;
        }
        Context tc = themedContext();
        int colorText = ContextCompat.getColor(tc, R.color.text_primary);
        int colorLine = ContextCompat.getColor(tc, R.color.line);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(6), dp(20), dp(6));

        final AlertDialog[] dialogHolder = new AlertDialog[1];
        for (int i = 0; i < list.size(); i++) {
            final PendingRequestDetector.PendingRequest req = list.get(i);
            final int reqIndex = i;
            TextView q = new TextView(this);
            q.setText(req.question.isEmpty()
                    ? getString(R.string.pending_question_fallback) : req.question);
            q.setTextColor(colorText);
            q.setTextSize(14f);
            q.setTypeface(Typeface.DEFAULT_BOLD);
            q.setPadding(0, dp(8), 0, dp(8));
            content.addView(q);
            for (int j = 0; j < req.options.size(); j++) {
                final int optIndex = j;
                final String optText = req.options.get(j);
                Button btn = new Button(this);
                btn.setText(optText);
                btn.setAllCaps(false);
                btn.setTextSize(13.5f);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.bottomMargin = dp(8);
                btn.setLayoutParams(blp);
                btn.setOnClickListener(v -> {
                    if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                    clickPendingOption(accountId, reqIndex, optIndex, optText);
                });
                content.addView(btn);
            }
            if (i < list.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(colorLine);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
                dlp.topMargin = dp(6);
                dlp.bottomMargin = dp(6);
                divider.setLayoutParams(dlp);
                content.addView(divider);
            }
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        dialogHolder[0] = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.pending_dialog_title_fmt, a.name))
                .setView(scroll)
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    /**
     * 在目标账号 WebView 里点击浮层所选的选项按钮（不切换当前账号窗口）；
     * 点击后短延时对该账号重新检测，刷新徽标。
     */
    private void clickPendingOption(final long accountId, int requestIndex, int optionIndex,
                                    String optionText) {
        WebView wv = webViews.get(accountId);
        if (wv == null) {
            Toast.makeText(this, R.string.pending_toast_gone, Toast.LENGTH_SHORT).show();
            pendingByAccount.remove(accountId);
            renderAccountsIfIdle();
            return;
        }
        try {
            wv.evaluateJavascript(
                    PendingRequestDetector.buildClickScript(requestIndex, optionIndex, optionText),
                    value -> {
                        String result = PendingRequestDetector.unwrapEvaluateValue(value);
                        if (PendingRequestDetector.CLICK_STALE.equals(result)) {
                            Toast.makeText(this, R.string.pending_toast_stale,
                                    Toast.LENGTH_SHORT).show();
                        }
                        mainHandler.postDelayed(() -> {
                            WebView w2 = webViews.get(accountId);
                            if (w2 != null) detectPendingFor(accountId, w2);
                        }, 900);
                    });
        } catch (Exception ignored) {
            // 点击脚本异常不影响主流程；轮询会把徽标刷新到最新状态
        }
    }

    private void refreshTaskBoardVisibility() {
        if (railTaskWrap != null) {
            railTaskWrap.setVisibility(taskBoardEnabled ? View.VISIBLE : View.GONE);
        }
        if (drawerTabBar != null) {
            drawerTabBar.setVisibility(taskBoardEnabled ? View.VISIBLE : View.GONE);
        }
        if (!taskBoardEnabled) {
            showingTaskTab = false;
        }
        boolean showTasks = taskBoardEnabled && showingTaskTab;
        if (accountListWrap != null) {
            accountListWrap.setVisibility(showTasks ? View.GONE : View.VISIBLE);
        }
        if (taskBoardPanel != null) {
            taskBoardPanel.setVisibility(showTasks ? View.VISIBLE : View.GONE);
        }
        Context tc = themedContext();
        int selectedText = ContextCompat.getColor(tc, R.color.text_primary);
        int unselectedText = ContextCompat.getColor(tc, R.color.text_muted);
        if (tabAccounts != null) {
            tabAccounts.setBackground(showTasks ? null
                    : ContextCompat.getDrawable(tc, R.drawable.bg_segment_selected));
            tabAccounts.setTextColor(showTasks ? unselectedText : selectedText);
        }
        if (tabTasks != null) {
            tabTasks.setBackground(showTasks
                    ? ContextCompat.getDrawable(tc, R.drawable.bg_segment_selected) : null);
            tabTasks.setTextColor(showTasks ? selectedText : unselectedText);
        }
    }

    private void renderTaskBoard() {
        renderTaskBoard(false);
    }

    private void renderTaskBoard(boolean forceList) {
        if (!taskBoardEnabled) {
            if (railTaskBadge != null) railTaskBadge.setVisibility(View.GONE);
            if (tabTasks != null) tabTasks.setText(R.string.tab_tasks);
            if (taskList != null && taskList.getChildCount() > 0) taskList.removeAllViews();
            taskListDirty = false;
            return;
        }
        TaskBoardStore.Snapshot snap = taskBoard.snapshot();
        if (railTaskBadge != null) {
            if (snap.totalCount() == 0) {
                railTaskBadge.setVisibility(View.GONE);
            } else {
                railTaskBadge.setVisibility(View.VISIBLE);
                railTaskBadge.setText(snap.totalCount() > 99 ? "99+" : String.valueOf(snap.totalCount()));
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(8));
                int color = snap.needsReviewCount > 0 ? 0xFFF59E0B
                        : (snap.runningCount > 0 ? 0xFF3B82F6 : 0xFF16A34A);
                bg.setColor(color);
                railTaskBadge.setBackground(bg);
            }
        }
        if (tabTasks != null) {
            tabTasks.setText(snap.totalCount() > 0
                    ? getString(R.string.tab_tasks_count, snap.totalCount())
                    : getString(R.string.tab_tasks));
        }
        if (taskList == null) return;

        boolean listVisible = forceList
                || (taskBoardEnabled && showingTaskTab
                && drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent));
        if (!listVisible) {
            taskListDirty = true;
            return;
        }
        taskListDirty = false;

        if (taskBoardSummary != null) {
            if (snap.totalCount() == 0) {
                taskBoardSummary.setText(R.string.task_board_empty_summary);
            } else {
                StringBuilder sb = new StringBuilder();
                if (snap.needsReviewCount > 0) {
                    sb.append(getString(R.string.task_summary_review, snap.needsReviewCount));
                }
                if (snap.runningCount > 0) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(getString(R.string.task_summary_running, snap.runningCount));
                }
                if (snap.completedCount > 0) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(getString(R.string.task_summary_completed, snap.completedCount));
                }
                taskBoardSummary.setText(sb.toString());
            }
        }
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setVisibility(snap.totalCount() > 0 ? View.VISIBLE : View.GONE);
        }
        if (taskBoardEmpty != null) {
            taskBoardEmpty.setVisibility(snap.totalCount() == 0 ? View.VISIBLE : View.GONE);
        }

        taskList.removeAllViews();
        if (snap.totalCount() == 0) return;

        Context tc = themedContext();
        List<TaskBoardStore.TaskBrief> inProgress = new ArrayList<>();
        List<TaskBoardStore.TaskBrief> done = new ArrayList<>();
        for (TaskBoardStore.TaskBrief b : snap.tasks) {
            if (b.state == TaskBoardStore.State.COMPLETED) done.add(b);
            else inProgress.add(b);
        }
        if (!inProgress.isEmpty()) {
            taskList.addView(makeTaskSectionHeader(tc, getString(R.string.task_section_in_progress, inProgress.size())));
            for (TaskBoardStore.TaskBrief b : inProgress) {
                taskList.addView(makeTaskCard(tc, b));
            }
        }
        if (!done.isEmpty()) {
            taskList.addView(makeTaskSectionHeader(tc, getString(R.string.task_section_completed, done.size())));
            for (TaskBoardStore.TaskBrief b : done) {
                taskList.addView(makeTaskCard(tc, b));
            }
        }
    }

    private View makeTaskSectionHeader(Context tc, String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
        tv.setTextSize(11f);
        tv.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(6);
        lp.leftMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View makeTaskCard(Context tc, TaskBoardStore.TaskBrief brief) {
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        card.setPadding(dp(11), dp(9), dp(9), dp(9));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(8);
        card.setLayoutParams(clp);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        Account acct = store.findById(brief.accountId);
        if (acct != null) {
            topRow.addView(makeTile(tc, acct, dp(22), 11f));
            View gap = new View(this);
            topRow.addView(gap, new LinearLayout.LayoutParams(dp(6), 1));
        }

        TextView accName = new TextView(this);
        accName.setText(acct != null ? acct.name : getString(R.string.task_account_fallback, brief.accountId));
        accName.setTextColor(textPrimary);
        accName.setTextSize(12f);
        accName.setTypeface(null, Typeface.BOLD);
        accName.setMaxLines(1);
        accName.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(accName, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String statusLabel;
        int statusColor;
        if (brief.state == TaskBoardStore.State.NEEDS_REVIEW) {
            statusLabel = getString(R.string.task_status_review);
            statusColor = 0xFFD97706;
        } else if (brief.evicted) {
            statusLabel = getString(R.string.task_status_evicted);
            statusColor = 0xFF64748B;
        } else if (brief.state == TaskBoardStore.State.COMPLETED) {
            statusLabel = getString(R.string.task_status_completed);
            statusColor = 0xFF16A34A;
        } else {
            statusLabel = getString(R.string.task_status_running);
            statusColor = 0xFF2563EB;
        }
        TextView badge = new TextView(this);
        badge.setText(statusLabel);
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(10f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.RECTANGLE);
        badgeBg.setCornerRadius(dp(6));
        badgeBg.setColor(statusColor);
        badge.setBackground(badgeBg);
        topRow.addView(badge);

        TextView btnRemove = new TextView(this);
        btnRemove.setText("×");
        btnRemove.setTextColor(textMuted);
        btnRemove.setTextSize(16f);
        btnRemove.setTypeface(null, Typeface.BOLD);
        btnRemove.setGravity(Gravity.CENTER);
        btnRemove.setMinWidth(dp(26));
        btnRemove.setPadding(dp(4), 0, dp(4), 0);
        btnRemove.setOnClickListener(v -> {
            taskBoard.remove(brief.key);
            renderTaskBoard();
        });
        topRow.addView(btnRemove);

        card.addView(topRow);

        TextView titleView = new TextView(this);
        titleView.setText(localizeTaskText(brief.title));
        titleView.setTextColor(textPrimary);
        titleView.setTextSize(13f);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(5);
        titleView.setLayoutParams(tlp);
        card.addView(titleView);

        if (brief.summary != null && !brief.summary.isEmpty()) {
            TextView summaryView = new TextView(this);
            summaryView.setText(localizeTaskText(brief.summary));
            summaryView.setTextColor(textMuted);
            summaryView.setTextSize(11.5f);
            summaryView.setMaxLines(2);
            summaryView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(2);
            summaryView.setLayoutParams(slp);
            card.addView(summaryView);
        }

        card.setOnClickListener(v -> openTaskBrief(brief));
        return card;
    }

    private void openTaskBrief(TaskBoardStore.TaskBrief brief) {
        taskBoard.remove(brief.key);
        renderTaskBoard();
        Account a = store.findById(brief.accountId);
        if (a == null) {
            toast(getString(R.string.toast_account_missing));
            return;
        }
        boolean ok = switchTo(a.id, false);
        if (ok && currentWebView != null && MuseUrlHelper.isMusePage(brief.chatUrl)) {
            String curUrl = currentWebView.getUrl();
            String curNorm = TaskBoardStore.normalizeChatUrl(curUrl);
            if (!brief.chatUrl.equals(curNorm)
                    && (!START_URL.equals(brief.chatUrl) || !MuseUrlHelper.isMusePage(curUrl))) {
                currentWebView.loadUrl(brief.chatUrl);
            }
        }
    }

    private String query() {
        return searchInput != null ? searchInput.getText().toString().trim() : "";
    }

    /** 按 名称 + 标签 过滤（忽略大小写，空 query 全匹配） */
    private boolean matches(Account a, String q) {
        if (q.isEmpty()) return true;
        String key = q.toLowerCase();
        if (a.name.toLowerCase().contains(key)) return true;
        for (String t : a.tags) {
            if (t.toLowerCase().contains(key)) return true;
        }
        return false;
    }

    private void showSplashFor(Account a) {
        splashName.setText(a.name);
        splash.setVisibility(View.VISIBLE);
        splashShownAt = SystemClock.uptimeMillis();
        webContainer.removeCallbacks(hideSplashRunnable);
        // 已加载过的账号不会再次触发 onPageFinished，直接短延时收起
        Boolean loaded = webLoaded.get((int) a.id);
        if (loaded != null && loaded) {
            webContainer.postDelayed(hideSplashRunnable, 450);
        }
        // 兜底：加载异常时也不会卡在过渡层
        webContainer.postDelayed(hideSplashRunnable, SPLASH_TIMEOUT_MS);
    }

    private void hideSplash() {
        webContainer.removeCallbacks(hideSplashRunnable);
        splash.setVisibility(View.GONE);
    }

    private View makeRailAvatar(Context tc, Account a) {
        boolean active = a.id == store.getCurrentId();

        FrameLayout row = new FrameLayout(this);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        rlp.topMargin = dp(2);
        rlp.bottomMargin = dp(2);
        row.setLayoutParams(rlp);

        // 左侧边缘高对比选中指示条（类似 Discord / Slack，收缩态一眼辨认当前会话）
        if (active) {
            View bar = new View(this);
            bar.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_indicator));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    Math.max(dp(4), Math.round(getResources().getDisplayMetrics().density * 3.5f)),
                    dp(24),
                    Gravity.START | Gravity.CENTER_VERTICAL);
            row.addView(bar, blp);
        }

        // 外框 44dp + 内头像 36dp，留出完整 2dp 蓝环 + 2dp 呼吸间距，不再被头像本体遮挡
        FrameLayout wrap = new FrameLayout(this);
        wrap.setBackground(ContextCompat.getDrawable(tc,
                active ? R.drawable.bg_rail_active : R.drawable.bg_rail_btn));
        row.addView(wrap, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));

        View tile = makeTile(tc, a, dp(36), 19f);
        if (!active) {
            tile.setAlpha(darkTheme ? 0.68f : 0.82f);
        }
        wrap.addView(tile, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));

        View dot = new View(this);
        dot.setBackground(ContextCompat.getDrawable(tc,
                a.logged ? R.drawable.bg_dot_on : R.drawable.bg_dot_off));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(11), dp(11),
                Gravity.BOTTOM | Gravity.END);
        dlp.rightMargin = dp(2);
        dlp.bottomMargin = dp(2);
        wrap.addView(dot, dlp);

        List<PendingRequestDetector.PendingRequest> pending = pendingByAccount.get(a.id);
        if (pending != null && !pending.isEmpty()) {
            wrap.addView(makeRailPendingBadge(tc, a, pending.size()));
        }

        row.setOnClickListener(v -> switchTo(a.id, true));
        return row;
    }

    private View makeDrawerRow(Context tc, Account a) {
        int colorText = ContextCompat.getColor(tc, R.color.text_primary);
        int colorMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int colorDim = ContextCompat.getColor(tc, R.color.text_dim);
        int colorIcon = ContextCompat.getColor(tc, R.color.icon_gray);
        int colorGreen = ContextCompat.getColor(tc, R.color.green);
        int colorDotOff = ContextCompat.getColor(tc, R.color.dot_off);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(4);
        row.setLayoutParams(rlp);

        // 删除确认态
        if (confirmDelId == a.id) {
            row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
            TextView msg = new TextView(this);
            msg.setText(getString(R.string.confirm_delete_fmt, a.name));
            msg.setTextColor(colorText);
            msg.setTextSize(12.5f);
            msg.setLineSpacing(dp(2), 1f);
            row.addView(msg, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(makeTextBtn(tc, getString(R.string.btn_delete), true,
                    v -> deleteAccount(a.id)));
            row.addView(makeTextBtn(tc, getString(R.string.btn_cancel), false,
                    v -> {
                        confirmDelId = -1;
                        renderAccounts();
                    }));
            return row;
        }

        // 重命名编辑态
        if (editId == a.id) {
            row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
            row.addView(makeTile(tc, a, dp(48), 20f));

            EditText input = new EditText(this);
            input.setText(a.name);
            input.setTextColor(colorText);
            input.setHintTextColor(colorDim);
            input.setHint(R.string.rename_hint);
            input.setTextSize(13.5f);
            input.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rename));
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            input.setPadding(dp(10), dp(7), dp(10), dp(7));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ilp.leftMargin = dp(8);
            input.setLayoutParams(ilp);
            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    commitRename(a.id);
                    return true;
                }
                return false;
            });
            row.addView(input);
            renameInput = input;

            row.addView(makeIconBtn(tc, R.drawable.ic_check, 0xFFFFFFFF, R.drawable.bg_editbtn_ok,
                    getString(R.string.cd_rename), v -> commitRename(a.id)));
            row.addView(makeIconBtn(tc, R.drawable.ic_close, colorIcon, R.drawable.bg_editbtn,
                    getString(R.string.btn_cancel), v -> {
                        editId = -1;
                        renderAccounts();
                    }));
            row.post(() -> {
                input.requestFocus();
                input.selectAll();
            });
            return row;
        }

        // 常规态：iOS 同款一行 = 头像 + 名字 + 绿点副标题 + chevron
        row.setBackground(ContextCompat.getDrawable(tc, a.id == store.getCurrentId()
                ? R.drawable.bg_row_active : R.drawable.bg_row));
        row.addView(makeTile(tc, a, dp(48), 20f));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = dp(11);
        info.setLayoutParams(ilp);

        TextView name = new TextView(this);
        name.setText(a.name);
        name.setTextColor(colorText);
        name.setTextSize(14.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(name);

        String status = getString(a.logged ? R.string.status_logged : R.string.status_not_logged);
        String proxySrc = proxySourceText(a);
        if (proxySrc != null) status = status + " · " + proxySrc;
        if (a.tags != null && !a.tags.isEmpty()) {
            status = status + " · " + TextUtils.join(", ", a.tags);
        }
        SpannableString ss = new SpannableString("●  " + status);
        ss.setSpan(new ForegroundColorSpan(a.logged ? colorGreen : colorDotOff),
                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView sub = new TextView(this);
        sub.setText(ss);
        sub.setTextColor(colorMuted);
        sub.setTextSize(11.5f);
        sub.setPadding(0, dp(3), 0, 0);
        sub.setMaxLines(1);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(sub);

        row.addView(info);
        List<PendingRequestDetector.PendingRequest> pending = pendingByAccount.get(a.id);
        if (pending != null && !pending.isEmpty()) {
            row.addView(makePendingBadge(tc, a, pending.size()));
        }
        // iOS 同款：一行只有一个 chevron 进配置；重命名在配置页里改，删除走左滑。
        row.addView(makeIconBtn(tc, R.drawable.ic_chevron_right, colorIcon, R.drawable.bg_rail_btn,
                getString(R.string.cd_config), v -> openConfig(a.id)));

        attachAccountDrag(row, a);
        row.setOnClickListener(v -> switchTo(a.id, true));
        return row;
    }

    // ---------- 账号列表拖动排序（长按拖动，轻量实现，不引入 RecyclerView） ----------

    /**
     * 给常规态账号行挂拖动排序手势：触摸监听只记录按下位置、未进入拖动态一律放行
     * （不影响整行点击与行内按钮）；长按进入拖动态后 MOVE/UP 由拖动逻辑接管。
     * 搜索过滤中禁用拖动（子集重排语义不明确），重命名/删除确认态的行本身不挂此手势。
     */
    private void attachAccountDrag(final View row, final Account a) {
        row.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragLastRawY = ev.getRawY();
                    swipeStartRawX = ev.getRawX();
                    swipeStartRawY = ev.getRawY();
                    swipeDeleteFired = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (draggingAccount && dragRow == v) {
                        onAccountDragMove(ev.getRawY());
                        return true;
                    }
                    // iOS 同款左滑删除：横向左滑超过 72dp 且明显横向移动时进删除确认态。
                    // 长按拖动排序进行中不触发；触发后吞掉本次手势，避免误触切号。
                    if (!swipeDeleteFired && !draggingAccount && editId == -1) {
                        float dx = ev.getRawX() - swipeStartRawX;
                        float dy = ev.getRawY() - swipeStartRawY;
                        if (dx < -dp(72) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            swipeDeleteFired = true;
                            confirmDelId = a.id;
                            editId = -1;
                            row.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                            renderAccounts();
                            return true;
                        }
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (draggingAccount && dragRow == v) {
                        finishAccountDrag(true);
                        return true; // 吞掉这次抬手，避免在落点处误触发切号点击
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    if (draggingAccount && dragRow == v) {
                        finishAccountDrag(false);
                        return true;
                    }
                    break;
                default:
                    break;
            }
            return false;
        });
        row.setOnLongClickListener(v -> {
            if (draggingAccount || editId != -1 || confirmDelId != -1) return false;
            if (!query().isEmpty()) return false;
            if (store == null || store.all().size() < 2) return false;
            beginAccountDrag(row);
            return true;
        });
    }

    private void beginAccountDrag(View row) {
        int index = accountList != null ? accountList.indexOfChild(row) : -1;
        if (index < 0) return;
        draggingAccount = true;
        dragRow = row;
        dragStartIndex = index;
        dragTargetIndex = index;
        dragStartRawY = dragLastRawY;
        ViewGroup.LayoutParams lp = row.getLayoutParams();
        int bottomMargin = lp instanceof ViewGroup.MarginLayoutParams
                ? ((ViewGroup.MarginLayoutParams) lp).bottomMargin : 0;
        dragSlotHeight = row.getHeight() + bottomMargin;
        // 拖动态视觉反馈：半透明 + 抬升阴影 + 激活态背景，明确区别于静止行
        row.setAlpha(0.85f);
        row.setElevation(dp(8));
        row.setBackground(ContextCompat.getDrawable(themedContext(), R.drawable.bg_row_active));
        // 拖动期间不让外层 ScrollView 抢手势
        if (accountList.getParent() != null) {
            accountList.getParent().requestDisallowInterceptTouchEvent(true);
        }
        row.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    private void onAccountDragMove(float rawY) {
        if (dragRow == null || accountList == null) return;
        float dy = rawY - dragStartRawY;
        int rowHeight = dragRow.getHeight();
        int top = dragRow.getTop();
        // 钳制在列表范围内，避免把行拖出可视区丢失
        dy = Math.max(-top, Math.min(dy, accountList.getHeight() - top - rowHeight));
        dragRow.setTranslationY(dy);
        float center = top + rowHeight / 2f + dy;
        int count = accountList.getChildCount();
        int target = dragStartIndex;
        for (int i = 0; i < count; i++) {
            if (i == dragStartIndex) continue;
            View sib = accountList.getChildAt(i);
            float sibCenter = sib.getTop() + sib.getHeight() / 2f;
            if (i < dragStartIndex && center < sibCenter) {
                target = Math.min(target, i);
            } else if (i > dragStartIndex && center > sibCenter) {
                target = Math.max(target, i);
            }
        }
        if (target != dragTargetIndex) {
            dragTargetIndex = target;
            updateDragSiblingOffsets();
        }
    }

    /** 兄弟行让位动画：落在 [落点, 起点] 区间内的行平移一个槽位，空出的位置即落点指示 */
    private void updateDragSiblingOffsets() {
        int count = accountList.getChildCount();
        for (int i = 0; i < count; i++) {
            if (i == dragStartIndex) continue;
            View sib = accountList.getChildAt(i);
            float offset = 0f;
            if (dragTargetIndex < dragStartIndex && i >= dragTargetIndex && i < dragStartIndex) {
                offset = dragSlotHeight;
            } else if (dragTargetIndex > dragStartIndex && i <= dragTargetIndex && i > dragStartIndex) {
                offset = -dragSlotHeight;
            }
            if (sib.getTranslationY() != offset) {
                sib.animate().translationY(offset).setDuration(160).start();
            }
        }
    }

    private void finishAccountDrag(boolean commit) {
        int from = dragStartIndex;
        int to = dragTargetIndex;
        draggingAccount = false;
        dragRow = null;
        dragStartIndex = -1;
        dragTargetIndex = -1;
        if (accountList != null && accountList.getParent() != null) {
            accountList.getParent().requestDisallowInterceptTouchEvent(false);
        }
        // 无搜索过滤时行序号与存储序号一一对应（拖动只在无过滤时启用）
        boolean moved = commit && store != null && from >= 0 && to >= 0 && from != to
                && store.move(from, to);
        if (moved) {
            // 顺序变了：盖顺序时间戳，随防抖同步把 accountOrder 传播到对端
            store.setSyncOrderUpdatedAt(System.currentTimeMillis());
        }
        renderAccounts();
        if (moved) NasSync.requestDelayed(syncHost);
    }

    /**
     * 账号行上的生效代理来源文案：「代理：家里 / 外面」。
     * 已解析用解析结果；未解析时仅固定模式能定案，Auto 返回 null（解析完成后刷新补上）；
     * 未配任何代理返回 null 不显示。
     */
    private String proxySourceText(Account a) {
        boolean configured = !a.proxyHome.trim().isEmpty()
                || !a.proxyOutside.trim().isEmpty() || !a.proxy.trim().isEmpty();
        if (!configured) return null;
        String source = a.effectiveSource;
        if (source == null || source.isEmpty()) {
            String mode = ProxyResolver.normalizeMode(a.proxyMode);
            if (ProxyResolver.MODE_HOME.equals(mode)) source = ProxyResolver.SOURCE_HOME;
            else if (ProxyResolver.MODE_OUTSIDE.equals(mode)) source = ProxyResolver.SOURCE_OUTSIDE;
            else return null;
        }
        if (ProxyResolver.SOURCE_HOME.equals(source)) return getString(R.string.account_proxy_home);
        if (ProxyResolver.SOURCE_OUTSIDE.equals(source)) return getString(R.string.account_proxy_outside);
        return null;
    }

    /** 账号头像磁贴：图片头像（圆角位图）优先，否则文字磁贴（按字宽自动缩放，双字不换行不裁切） */
    private View makeTile(Context tc, Account a, int sizePx, float textSp) {
        return AvatarTile.create(tc, sizePx, textSp, a);
    }

    private ImageButton makeIconBtn(Context tc, int icon, int tint, int bg, String cd,
                                    View.OnClickListener onClick) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setBackground(ContextCompat.getDrawable(tc, bg));
        b.setContentDescription(cd);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(6), dp(6), dp(6), dp(6));
        b.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(30));
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView makeTextBtn(Context tc, String text, boolean danger,
                                 View.OnClickListener onClick) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(danger ? 0xFFFFFFFF : ContextCompat.getColor(tc, R.color.btn_gray_text));
        b.setTextSize(12);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ContextCompat.getDrawable(tc,
                danger ? R.drawable.bg_delbtn_ok : R.drawable.bg_editbtn));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    // ---------- 其他 ----------

    // ---------- WebView 内核升级首跑流程（WebViewUpgrade） ----------
    //
    // 华为 WebView 114 不满足 MULTI_PROFILE（多账号隔离要 115+），系统又不让切
    // 实现。旧弹窗跳 Play 商店，在无 GMS 的华为上是死路，换成：先试手机上已装
    // 的 Chrome 122 当内核（零下载），不行再下载 Google WebView 122；成功后
    // 冷重启，Application 启动时提前换好内核，关卡即通过。
    // 注意：这里在 setContentView 之前被调用，界面只有这个弹窗。

    /** 内核首跑当前选择：0 未选 / 1 已装 Chrome / 2 下载 Google WebView 122 */
    private int kernelChoice = KernelStore.KIND_NONE;
    private AlertDialog kernelDialog;
    private TextView kernelStatusView;
    private ProgressBar kernelProgressView;
    private Button kernelPrimaryBtn;
    private Button kernelSecondaryBtn;
    private boolean kernelCallbackRegistered;
    /**
     * 安全模式：上次启动在换核/建 WebView 时崩溃，Application 已跳过换核钩子。
     * 本次启动用系统内核 114、默认 Profile 单账号打开；切号被拦（会串登录态），
     * 直到用户在弹窗里点“重试内核”或一次正常启动成功把它清掉。
     */
    private boolean safeMode;
    /** 启动标记已清（首页面加载完成或无账号），只做一次。 */
    private boolean startupMarkedOk;

    /** 库的回调已在主线程投递；runOnUiThread 是防御性处理。 */
    private final UpgradeCallback kernelCallback = new UpgradeCallback() {
        @Override
        public void onUpgradeProcess(float percent) {
            runOnUiThread(() -> {
                int p = Math.round(percent * 100);
                if (kernelProgressView != null) {
                    kernelProgressView.setVisibility(View.VISIBLE);
                    kernelProgressView.setProgress(p);
                }
                if (kernelStatusView != null) {
                    kernelStatusView.setText(getString(R.string.kernel_status_downloading, p));
                }
            });
        }

        @Override
        public void onUpgradeComplete() {
            runOnUiThread(() -> {
                if (kernelProgressView != null) kernelProgressView.setProgress(100);
                if (kernelStatusView != null) {
                    kernelStatusView.setText(R.string.kernel_status_done);
                }
                if (kernelPrimaryBtn != null) {
                    kernelPrimaryBtn.setVisibility(View.VISIBLE);
                    kernelPrimaryBtn.setText(R.string.kernel_restart_now);
                    kernelPrimaryBtn.setOnClickListener(v -> {
                        try {
                            restartApp();
                        } catch (Throwable t) {
                            finish();
                        }
                    });
                }
                if (kernelSecondaryBtn != null) kernelSecondaryBtn.setVisibility(View.GONE);
            });
        }

        @Override
        public void onUpgradeError(Throwable throwable) {
            runOnUiThread(() -> {
                if (kernelStatusView != null) {
                    String msg = throwable == null ? "" : String.valueOf(throwable.getMessage());
                    kernelStatusView.setText(getString(R.string.kernel_status_error, msg));
                }
                // 库里换内核失败后同进程内重试没有意义：replace 一旦跑到 checkWebView
                // 那一步就会新建一个 WebView 做试探，进程里从此有了 WebView 实例，
                // 再调 upgrade 必被 checkPreconditions 以
                // "WebView only can replace before System WebView init" 拦住。
                // 所以这里的重试一律冷重启，让 Application 在干净进程里重试。
                if (kernelPrimaryBtn != null) {
                    kernelPrimaryBtn.setVisibility(View.VISIBLE);
                    kernelPrimaryBtn.setText(R.string.kernel_restart_retry);
                    kernelPrimaryBtn.setOnClickListener(v -> restartApp());
                }
                if (kernelSecondaryBtn != null) {
                    kernelSecondaryBtn.setVisibility(View.VISIBLE);
                    kernelSecondaryBtn.setText(R.string.kernel_try_other_restart);
                    kernelSecondaryBtn.setOnClickListener(v -> {
                        int other = kernelChoice == KernelStore.KIND_CHROME_PACKAGE
                                ? KernelStore.KIND_DOWNLOAD_GOOGLE
                                : KernelStore.KIND_CHROME_PACKAGE;
                        if (other == KernelStore.KIND_CHROME_PACKAGE) {
                            KernelStore.selectChromePackage(MainActivity.this);
                        } else {
                            KernelStore.selectDownloadGoogle(MainActivity.this);
                        }
                        restartApp();
                    });
                }
            });
        }
    };

    /** 下载阶段失败（还没进库里换内核，进程是干净的）：原地重试，断点续传继续下。 */
    private void showDownloadError(Throwable throwable) {
        runOnUiThread(() -> {
            if (kernelStatusView != null) {
                String msg = throwable == null ? "" : String.valueOf(throwable.getMessage());
                kernelStatusView.setText(getString(R.string.kernel_status_error, msg));
            }
            if (kernelPrimaryBtn != null) {
                kernelPrimaryBtn.setVisibility(View.VISIBLE);
                kernelPrimaryBtn.setText(R.string.kernel_retry);
                kernelPrimaryBtn.setOnClickListener(v -> startKernelUpgrade(kernelChoice));
            }
            if (kernelSecondaryBtn != null) {
                kernelSecondaryBtn.setVisibility(View.VISIBLE);
                kernelSecondaryBtn.setText(R.string.kernel_try_other);
                kernelSecondaryBtn.setOnClickListener(v -> startKernelUpgrade(
                        kernelChoice == KernelStore.KIND_CHROME_PACKAGE
                                ? KernelStore.KIND_DOWNLOAD_GOOGLE
                                : KernelStore.KIND_CHROME_PACKAGE));
            }
        });
    }

    private void ensureKernelCallback() {
        if (!kernelCallbackRegistered) {
            WebViewUpgrade.addUpgradeCallback(kernelCallback);
            kernelCallbackRegistered = true;
        }
    }

    /** 首跑弹窗：MULTI_PROFILE 不满足时在 onCreate 里调（setContentView 之前）。 */
    private void showKernelSetup() {
        kernelChoice = KernelStore.getKind(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(4), dp(8), dp(4), dp(4));

        kernelStatusView = new TextView(this);
        kernelStatusView.setTextSize(14f);
        kernelStatusView.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        kernelStatusView.setLineSpacing(dp(2), 1f);
        root.addView(kernelStatusView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        kernelProgressView = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        kernelProgressView.setMax(100);
        kernelProgressView.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(12);
        root.addView(kernelProgressView, plp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(16);
        root.addView(btnRow, blp);

        kernelPrimaryBtn = new Button(this);
        kernelSecondaryBtn = new Button(this);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b2.leftMargin = dp(8);
        btnRow.addView(kernelPrimaryBtn, b1);
        btnRow.addView(kernelSecondaryBtn, b2);

        kernelDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.kernel_title)
                .setView(root)
                .setCancelable(false)
                .setNegativeButton(R.string.btn_exit, (d, w) -> finish())
                .show();

        if (WebViewUpgrade.isCompleted()) {
            // hook 已成，但关卡仍不过：读库里替换包的版本号验新内核是否真的在用。
            // 验过就直接给重启入口；验不过说明替换没生效，不能谎报“已就绪”。
            if (isUpgradeVersionActive()) {
                kernelCallback.onUpgradeComplete();
            } else {
                kernelCallback.onUpgradeError(
                        new RuntimeException(getString(R.string.kernel_status_not_applied)));
            }
        } else if (WebViewUpgrade.isProcessing()) {
            // Application 启动时已经在换内核：只挂回调看进度。
            ensureKernelCallback();
            int p = Math.round(WebViewUpgrade.getUpgradeProcess() * 100);
            kernelProgressView.setVisibility(View.VISIBLE);
            kernelProgressView.setProgress(p);
            kernelStatusView.setText(getString(R.string.kernel_status_downloading, p));
            kernelPrimaryBtn.setVisibility(View.GONE);
            kernelSecondaryBtn.setVisibility(View.GONE);
        } else if (WebViewUpgrade.isFailed() && WebViewUpgrade.getUpgradeError() != null) {
            // Application 启动时试过一次已失败：先报失败原因，再给重试/换方式。
            kernelCallback.onUpgradeError(WebViewUpgrade.getUpgradeError());
        } else {
            kernelStatusView.setText(R.string.kernel_status_choose);
            kernelPrimaryBtn.setText(R.string.kernel_use_chrome);
            kernelPrimaryBtn.setOnClickListener(v -> startKernelUpgrade(KernelStore.KIND_CHROME_PACKAGE));
            kernelSecondaryBtn.setText(R.string.kernel_download);
            kernelSecondaryBtn.setOnClickListener(v -> startKernelUpgrade(KernelStore.KIND_DOWNLOAD_GOOGLE));
        }
    }

    /**
     * 换核是否真的生效：读库里已替换的内核包版本号（换核时库已解析好，不用
     * 再建 WebView）。之前用真实 WebView 的 UA 验（isUpgradedKernelActive），
     * 但在鸿蒙上、setContentView 之前建 WebView 会原生崩溃（白屏闪退），
     * 所以改成读库里的版本号。版本号是库换核时加载的替换包信息，不是系统
     * getCurrentWebViewPackage（鸿蒙上那个接口绕过 hook、永远报旧内核 114）。
     */
    private boolean isUpgradeVersionActive() {
        try {
            String v = WebViewUpgrade.getUpgradeWebViewVersion();
            if (v == null) return false;
            int dot = v.indexOf('.');
            String majorStr = dot < 0 ? v : v.substring(0, dot);
            return Integer.parseInt(majorStr) >= 115;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 启动成功：首页面加载完成（或无账号）时调一次。清启动标记；非安全模式
     *  启动才清安全模式位（安全模式启动成功不代表内核修好了，不能清）。 */
    private void markStartupSucceeded() {
        if (startupMarkedOk) return;
        startupMarkedOk = true;
        KernelStore.clearStartupMarker(this);
        if (!safeMode) {
            KernelStore.clearSafeMode(this);
        }
    }

    /** 安全模式弹窗：解释为什么单账号，并给“重试内核”的出口。 */
    private void showSafeModeDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.safe_mode_title)
                .setMessage(R.string.safe_mode_message)
                .setPositiveButton(R.string.safe_mode_retry_kernel, (d, w) -> {
                    KernelStore.clearSafeMode(this);
                    KernelStore.clearStartupMarker(this);
                    restartApp();
                })
                .setNegativeButton(R.string.safe_mode_continue, (d, w) -> d.dismiss())
                .setCancelable(false)
                .show();
    }

    /**
     * 开始一次内核升级。每次都用 KernelStore 现造新 UpgradeSource：旧实例会
     * 缓存上一次的失败，复用会直接回调失败。进行中时不重复触发，只看进度。
     */
    private void startKernelUpgrade(int kind) {
        if (WebViewUpgrade.isProcessing()) {
            ensureKernelCallback();
            return;
        }
        if (WebViewUpgrade.isCompleted()) {
            kernelCallback.onUpgradeComplete();
            return;
        }
        kernelChoice = kind;
        if (kind == KernelStore.KIND_CHROME_PACKAGE) {
            KernelStore.selectChromePackage(this);
        } else {
            KernelStore.selectDownloadGoogle(this);
        }
        ensureKernelCallback();
        if (kernelProgressView != null) {
            kernelProgressView.setVisibility(View.VISIBLE);
            kernelProgressView.setProgress(0);
        }
        if (kernelStatusView != null) {
            kernelStatusView.setText(R.string.kernel_status_starting);
        }
        if (kernelPrimaryBtn != null) kernelPrimaryBtn.setVisibility(View.GONE);
        if (kernelSecondaryBtn != null) kernelSecondaryBtn.setVisibility(View.GONE);
        if (kind == KernelStore.KIND_DOWNLOAD_GOOGLE && !KernelStore.isDownloaded(this)) {
            // 库 0.1.0 没有下载源：先自己下载 APK（约 200MB，断点续传），下完再调库换内核。
            new Thread(() -> {
                try {
                    KernelStore.downloadGoogleKernel(getApplicationContext(),
                            p -> kernelCallback.onUpgradeProcess(p));
                    runOnUiThread(() -> {
                        ensureKernelCallback();
                        try {
                            WebViewUpgrade.upgrade(KernelStore.toUpgradeSource(getApplicationContext()));
                        } catch (Throwable t) {
                            kernelCallback.onUpgradeError(t);
                        }
                    });
                } catch (Throwable t) {
                    runOnUiThread(() -> showDownloadError(t));
                }
            }).start();
            return;
        }
        try {
            WebViewUpgrade.upgrade(KernelStore.toUpgradeSource(getApplicationContext()));
        } catch (Throwable t) {
            kernelCallback.onUpgradeError(t);
        }
    }

    /** 冷重启：回启动页开新任务栈，再杀掉当前进程。新进程启动时 Application 会提前换好内核。 */
    private void restartApp() {
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(intent);
            }
        } catch (Throwable ignored) {
        } finally {
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** M3: 账号存储损坏/自愈提示（takeLoadNotice 取走即清，不重复弹） */
    private void checkStoreNotice() {
        String n = store.takeLoadNotice();
        if ("recovered".equals(n)) {
            toast(getString(R.string.toast_store_recovered));
        } else if ("corrupt".equals(n)) {
            toast(getString(R.string.toast_store_corrupt));
        }
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
