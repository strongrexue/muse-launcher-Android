package com.seekstars.muselauncher;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 代理诊断页（仅诊断构建 BuildConfig.DIAG=true 可达；正式版无入口，
 * 即便被直接拉起也会立刻 finish）。
 *
 * 用途：在手机上复现代理链路故障——打开时先记一行网络类型/当前账号/生效代理，
 * 点「检测当前账号代理」对生效代理跑 ProxyChecker 全流程，ProxyChecker 的拆步
 * 探针、LocalProxyBridge 的桥事件、ProxyHelper 的下发规则都会汇进 DiagLog，
 * 本页滚动展示，可整段复制出来（或截图）供定位。
 *
 * 另有「抓取页面滚动信息」：给 muse.ai 弹层面板在 WebView 里滑不动的问题量
 * 滚动容器几何/计算样式——点它只置 ScrollProbe 待办标记并 finish，真正的探针
 * JS 由 MainActivity.onResume 对当前账号 WebView 执行，结果同样汇进 DiagLog。
 *
 * 界面全部代码构建，不占正式版资源；文案为诊断专用中文硬编码。
 */
public class DiagActivity extends Activity {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private AccountsStore store;
    private TextView logView;
    private ScrollView scrollView;
    private Button checkButton;
    private String lastShown = "";
    private boolean checking;

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refreshLogView();
            mainHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!BuildConfig.DIAG) {
            finish();
            return;
        }
        store = new AccountsStore(this);
        buildUi();
        DiagLog.log("Diag", "打开诊断页（版本 " + BuildConfig.VERSION_NAME + "）");
        logContextLineAsync();
    }

    private void buildUi() {
        int pad = dp(14);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("代理诊断");
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        checkButton = new Button(this);
        checkButton.setText("检测当前账号代理");
        checkButton.setOnClickListener(v -> runCurrentAccountCheck());
        row.addView(checkButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Button copyButton = new Button(this);
        copyButton.setText("复制日志");
        copyButton.setOnClickListener(v -> copyLog());
        row.addView(copyButton);
        Button clearButton = new Button(this);
        clearButton.setText("清空");
        clearButton.setOnClickListener(v -> {
            DiagLog.clear();
            lastShown = "\u0000"; // 强制下一拍刷新
            refreshLogView();
        });
        row.addView(clearButton);
        root.addView(row);

        // 页面滚动探针：先在 WebView 里打开滑不动的面板，再点此按钮排队，
        // 回到 MainActivity 时对当前账号 WebView 执行探针 JS，结果进 DiagLog。
        Button probeButton = new Button(this);
        probeButton.setText("抓取页面滚动信息");
        probeButton.setOnClickListener(v -> queueScrollProbe());
        root.addView(probeButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView probeHint = new TextView(this);
        probeHint.setText("滚动探针用法：先回主界面在页面里打开滑不动的面板，"
                + "再进本页点上面按钮；返回主界面后探针自动执行，重开本页看日志（标签 ScrollProbe）。");
        probeHint.setTextSize(11);
        root.addView(probeHint);

        scrollView = new ScrollView(this);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setPadding(dp(6), dp(6), dp(6), dp(6));
        scrollView.addView(logView);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mainHandler.post(refresher);
    }

    @Override
    protected void onPause() {
        mainHandler.removeCallbacks(refresher);
        super.onPause();
    }

    /** 打开页面时的一行上下文：网络类型 + 当前账号名 + 生效代理摘要（脱敏） */
    private void logContextLineAsync() {
        DiagNet.logNow(this);
        new Thread(() -> {
            Account account = currentAccount();
            if (account == null) {
                DiagLog.log("Diag", "当前账号: （无）");
                return;
            }
            ProxyResolver.Result effective = resolveEffective(account);
            DiagLog.log("Diag", "当前账号: " + account.name
                    + "，生效代理: " + ProxyChecker.describe(effective.proxy)
                    + "（来源: " + sourceName(effective.source) + "）");
        }, "diag-context").start();
    }

    /** 「抓取页面滚动信息」：置静态待办标记并返回主界面，MainActivity.onResume 消费标记执行探针 */
    private void queueScrollProbe() {
        ScrollProbe.request();
        DiagLog.log("ScrollProbe", "已排队：回主界面后对当前账号 WebView 执行滚动探针");
        Toast.makeText(this, "已排队，返回主界面后自动抓取；再回本页看日志",
                Toast.LENGTH_LONG).show();
        finish();
    }

    /** 「检测当前账号代理」：先记网络类型，再对生效代理跑 ProxyChecker 全流程 */
    private void runCurrentAccountCheck() {
        if (checking) return;
        Account account = currentAccount();
        if (account == null) {
            Toast.makeText(this, "没有当前账号", Toast.LENGTH_SHORT).show();
            return;
        }
        checking = true;
        checkButton.setEnabled(false);
        DiagNet.logNow(this);
        DiagLog.log("Diag", "开始检测当前账号代理: " + account.name);
        new Thread(() -> {
            try {
                ProxyResolver.Result effective = resolveEffective(account);
                DiagLog.log("Diag", "检测目标: " + ProxyChecker.describe(effective.proxy)
                        + "（来源: " + sourceName(effective.source) + "）");
                // check 内部在 DIAG 构建会把探针各步与每次验证请求都写进 DiagLog
                ProxyChecker.check(effective.proxy);
            } finally {
                mainHandler.post(() -> {
                    checking = false;
                    checkButton.setEnabled(true);
                    refreshLogView();
                });
            }
        }, "diag-check").start();
    }

    /**
     * 与 MainActivity 切号时同一套生效代理解析：先 fallback，Auto 且两边都配了
     * 时再探家里 TCP 可达性后定案（只解析、不下发，不影响正在用的代理）。
     */
    private ProxyResolver.Result resolveEffective(Account account) {
        if (!ProxyResolver.needsProbe(account)) {
            return ProxyHelper.networkAwareFallback(account);
        }
        boolean reachable = ProxyHelper.probeReachable(
                account.proxyHome, ProxyResolver.PROBE_TIMEOUT_MS);
        return ProxyResolver.resolve(account, reachable);
    }

    private Account currentAccount() {
        if (store == null) return null;
        long id = store.getCurrentId();
        return id >= 0 ? store.findById(id) : null;
    }

    private static String sourceName(String source) {
        if (ProxyResolver.SOURCE_HOME.equals(source)) return "家里";
        if (ProxyResolver.SOURCE_OUTSIDE.equals(source)) return "外面";
        return "无";
    }

    private void copyLog() {
        String text = DiagLog.snapshot();
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("muse-diag-log", text));
            Toast.makeText(this, "日志已复制（" + DiagLog.size() + " 行）",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshLogView() {
        if (logView == null) return;
        String text = DiagLog.snapshot();
        if (text.equals(lastShown)) return;
        lastShown = text;
        logView.setText(text.isEmpty() ? "（暂无日志）" : text);
        scrollView.post(() -> scrollView.fullScroll(ScrollView.FOCUS_DOWN));
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
