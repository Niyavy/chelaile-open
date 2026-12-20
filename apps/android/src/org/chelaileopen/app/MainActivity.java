package org.chelaileopen.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.chelaileopen.app.ui.FavoritesScreen;
import org.chelaileopen.app.ui.LocationHelper;
import org.chelaileopen.app.ui.NearbyScreen;
import org.chelaileopen.app.ui.Screen;
import org.chelaileopen.app.ui.SearchScreen;
import org.chelaileopen.app.ui.SettingsScreen;
import org.chelaileopen.app.ui.Ui;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private FrameLayout content;
    private TextView titleView;
    private TextView backView;
    private LinearLayout nav;
    private final List<Screen> stack = new ArrayList<>();
    private int currentTab = 0;
    private int headerTopInset = 0;
    private final TextView[] tabViews = new TextView[4];

    /** 状态栏高度（px），用于顶栏内边距补偿 */
    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    /** 导航栏高度（px），用于底部导航避让手势条 */
    private int navBarHeight() {
        int id = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        App app = App.get(this);
        Ui.configure(app.lightMode(), app.fontScale());
        applySystemBars(app);
        buildLayout();
        LocationHelper.attach(this);
        int tab = savedInstanceState == null ? 0 : savedInstanceState.getInt("tab", 0);
        switchTab(Math.max(0, Math.min(3, tab)));
    }

    /** 沉浸式状态栏：内容延伸到状态栏下方，状态栏透明（参考 Nexio 的 enableEdgeToEdge） */
    private void applySystemBars(App app) {
        Window w = getWindow();
        boolean light = app.lightMode();
        if (Build.VERSION.SDK_INT >= 30) {
            // API 30+：edge-to-edge + 透明系统栏 + 亮色图标控制
            w.setDecorFitsSystemWindows(false);
            // 必须在 DecorView 创建后（setContentView / post 之后）再取 insets controller：
            // PhoneWindow.getInsetsController() 在 DecorView 为 null 时抛 NPE，
            // 之前在 onCreate 里直接调用导致启动即闪退。
            int appear = light
                    ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    : 0;
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Ui.SURFACE);
            w.getDecorView().post(() -> {
                try {
                    WindowInsetsController c = w.getInsetsController();
                    if (c != null) {
                        c.setSystemBarsAppearance(appear,
                                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
                    }
                } catch (Throwable ignored) {
                }
            });
        } else {
            w.setStatusBarColor(Ui.BG);
            w.setNavigationBarColor(Ui.SURFACE);
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (light) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            w.getDecorView().setSystemUiVisibility(flags);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("tab", currentTab);
    }

    private void buildLayout() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        // 内容从屏幕最顶开始（沉浸式），顶栏自己让出状态栏高度
        int statusBarH = statusBarHeight();
        final int baseTop = Ui.dp(this, 10);
        headerTopInset = baseTop + statusBarH;

        // 顶栏
        LinearLayout header = Ui.row(this);
        header.setBackgroundColor(Ui.SURFACE);
        header.setPadding(Ui.dp(this, 8), headerTopInset, Ui.dp(this, 12), Ui.dp(this, 10));
        backView = Ui.text(this, "‹", 30, Ui.TEXT, false);
        backView.setGravity(Gravity.CENTER);
        backView.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), Ui.dp(this, 2));
        backView.setOnClickListener(v -> pop());
        header.addView(backView, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        titleView = Ui.text(this, "", 18, Ui.TEXT, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = Ui.dp(this, 6);
        header.addView(titleView, titleLp);
        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content = new FrameLayout(this);
        content.setBackgroundColor(Ui.BG);
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部导航
        nav = Ui.row(this);
        nav.setBackgroundColor(Ui.SURFACE);
        int navBottom = navBarHeight();
        nav.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4) + navBottom);
        String[] labels = {"附近", "搜索", "关注", "设置"};
        String[] icons = {"◎", "⌕", "★", "⚙"};
        for (int i = 0; i < labels.length; i++) {
            LinearLayout item = Ui.column(this);
            item.setGravity(Gravity.CENTER);
            TextView icon = Ui.text(this, icons[i], 18, Ui.MUTED, false);
            icon.setGravity(Gravity.CENTER);
            TextView label = Ui.text(this, labels[i], 11, Ui.MUTED, false);
            label.setGravity(Gravity.CENTER);
            item.addView(icon);
            item.addView(label);
            final int idx = i;
            item.setOnClickListener(v -> {
                stack.clear();
                currentTab = idx;
                switchTab(idx);
            });
            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            itemLp.topMargin = Ui.dp(this, 4);
            itemLp.bottomMargin = Ui.dp(this, 4);
            nav.addView(item, itemLp);
            tabViews[i] = label;
        }
        root.addView(nav, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    private void switchTab(int index) {
        currentTab = index;
        for (int i = 0; i < tabViews.length; i++) {
            tabViews[i].setTextColor(i == index ? Ui.ACCENT : Ui.MUTED);
        }
        Screen screen;
        switch (index) {
            case 1:
                screen = new SearchScreen(this);
                break;
            case 2:
                screen = new FavoritesScreen(this);
                break;
            case 3:
                screen = new SettingsScreen(this);
                break;
            default:
                screen = new NearbyScreen(this);
                break;
        }
        push(screen);
    }

    public void push(Screen screen) {
        stack.add(screen);
        render();
    }

    public void pop() {
        if (stack.size() <= 1) return;
        Screen removed = stack.remove(stack.size() - 1);
        removed.onDestroy();
        render();
    }

    private void render() {
        Screen top = stack.get(stack.size() - 1);
        titleView.setText(top.title());
        backView.setVisibility(stack.size() > 1 ? View.VISIBLE : View.INVISIBLE);
        content.removeAllViews();
        content.addView(top.view(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        top.onResume();
    }

    @Override
    public void onBackPressed() {
        if (stack.size() > 1) {
            pop();
        } else {
            super.onBackPressed();
        }
    }

    public void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
