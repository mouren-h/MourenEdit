package mr.x.edithelper;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import mr.x.edithelper.ZoomImageView;

/**
 * 大图预览页：黑底 + 沉浸式 + 顶部关闭按钮 + 底部 1/N 计数器 + 手势缩放。
 *
 * 调用方式：
 * <pre>
 * ImagePreviewActivity.start(activity, urls, index);
 * </pre>
 */
public class ImagePreviewActivity extends AppCompatActivity {

    public static final String EXTRA_URLS = "extra_urls";
    public static final String EXTRA_INDEX = "extra_index";

    // 异步下载线程池 + LruCache，和列表页共用同一份思路
    private static final ExecutorService executor = Executors.newFixedThreadPool(3);
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static LruCache<String, Bitmap> bitmapCache;

    private ViewPager2 viewPager;
    private TextView tvIndicator;
    private final List<String> urls = new ArrayList<>();
    private int statusBarHeight = 0;

    /**
     * 静态启动方法
     *
     * @param context 调用方 Context（Activity 即可）
     * @param urls    所有图片链接（顺序与正文中的出现顺序一致）
     * @param index   起始展示下标
     */
    public static void start(Context context, List<String> urls, int index) {
        if (context == null || urls == null || urls.isEmpty()) return;
        Intent intent = new Intent(context, ImagePreviewActivity.class);
        intent.putStringArrayListExtra(EXTRA_URLS, new ArrayList<>(urls));
        intent.putExtra(EXTRA_INDEX, Math.max(0, index));
        if (!(context instanceof android.app.Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 沉浸式：状态栏透明 + 内容延伸
        setupWindow();

        // 获取数据
        ArrayList<String> data = getIntent().getStringArrayListExtra(EXTRA_URLS);
        if (data != null) urls.addAll(data);
        int startIndex = getIntent().getIntExtra(EXTRA_INDEX, 0);
        if (startIndex < 0 || startIndex >= urls.size()) startIndex = 0;

        setContentView(buildContentView());

        // ViewPager2 初始化
        viewPager.setAdapter(new ImagePagerAdapter());
        viewPager.setCurrentItem(startIndex, false);
        updateIndicator(startIndex);

        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateIndicator(position);
            }
        });
    }

    private void setupWindow() {
        Window window = getWindow();
        window.setBackgroundDrawableResource(android.R.color.black);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        statusBarHeight = getStatusBarHeight();
    }

    private int getStatusBarHeight() {
        int result = 0;
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resId > 0) result = getResources().getDimensionPixelSize(resId);
        return result;
    }

    private View buildContentView() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // 1. ViewPager2
        viewPager = new ViewPager2(this);
        viewPager.setOrientation(ViewPager2.ORIENTATION_HORIZONTAL);
        viewPager.setOffscreenPageLimit(1);
        FrameLayout.LayoutParams vpLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        root.addView(viewPager, vpLp);

        // 2. 顶部渐变遮罩 + 关闭按钮
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), statusBarHeight + dp(12), dp(16), dp(20));
        GradientDrawable topGradient = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x00000000});
        topBar.setBackground(topGradient);

        TextView btnClose = new TextView(this);
        btnClose.setText("✕");
        btnClose.setTextColor(Color.WHITE);
        btnClose.setTextSize(18);
        btnClose.setGravity(Gravity.CENTER);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setShape(GradientDrawable.OVAL);
        closeBg.setColor(0x40000000);
        btnClose.setBackground(closeBg);
        int btnSize = dp(38);
        btnClose.setLayoutParams(new LinearLayout.LayoutParams(btnSize, btnSize));
        btnClose.setOnClickListener(v -> finish());
        topBar.addView(btnClose);

        root.addView(topBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP));

        // 3. 底部渐变遮罩 + 计数器
        FrameLayout bottomBar = new FrameLayout(this);
        GradientDrawable bottomGradient = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xB3000000, 0x00000000});
        bottomBar.setBackground(bottomGradient);
        bottomBar.setPadding(dp(16), dp(40), dp(16),
                dp(16) + getNavigationBarHeight());

        tvIndicator = new TextView(this);
        tvIndicator.setTextColor(Color.WHITE);
        tvIndicator.setTextSize(14);
        tvIndicator.setGravity(Gravity.CENTER);
        tvIndicator.setPadding(dp(14), dp(6), dp(14), dp(6));
        GradientDrawable indicatorBg = new GradientDrawable();
        indicatorBg.setCornerRadius(dp(16));
        indicatorBg.setColor(0x66000000);
        tvIndicator.setBackground(indicatorBg);
        tvIndicator.setText("1/" + Math.max(1, urls.size()));

        FrameLayout.LayoutParams tvLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        bottomBar.addView(tvIndicator, tvLp);

        root.addView(bottomBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        return root;
    }

    private int getNavigationBarHeight() {
        int result = 0;
        int resId = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        if (resId > 0) result = getResources().getDimensionPixelSize(resId);
        return result;
    }

    private void updateIndicator(int position) {
        if (urls.isEmpty()) {
            tvIndicator.setText("0/0");
        } else {
            tvIndicator.setText((position + 1) + "/" + urls.size());
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ============================================================
    // Adapter
    // ============================================================

    private class ImagePagerAdapter extends RecyclerView.Adapter<ImagePagerAdapter.VH> {

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            // 整页 FrameLayout：ZoomImageView + 进度条 + 错误提示
            FrameLayout page = new FrameLayout(parent.getContext());
            page.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            ZoomImageView iv = new ZoomImageView(parent.getContext());
            iv.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            page.addView(iv);

            ProgressBar pb = new ProgressBar(parent.getContext());
            int ps = dp(38);
            FrameLayout.LayoutParams pbLp = new FrameLayout.LayoutParams(ps, ps, Gravity.CENTER);
            pb.setLayoutParams(pbLp);
            page.addView(pb);

            TextView error = new TextView(parent.getContext());
            error.setText("图片加载失败");
            error.setTextColor(0xFFB3B3B3);
            error.setTextSize(14);
            error.setGravity(Gravity.CENTER);
            error.setVisibility(View.GONE);
            error.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER));
            page.addView(error);

            return new VH(page, iv, pb, error);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            String url = urls.get(position);
            holder.imageView.reset();
            holder.imageView.setImageDrawable(null);
            holder.error.setVisibility(View.GONE);

            // 命中缓存
            Bitmap cached = getCache().get(url);
            if (cached != null) {
                holder.progressBar.setVisibility(View.GONE);
                holder.imageView.setImageBitmap(cached);
                return;
            }

            holder.progressBar.setVisibility(View.VISIBLE);
            final int boundPos = position;
            loadImage(url, bitmap -> {
                // 防止 ViewPager 复用导致图片错位
                if (holder.getBindingAdapterPosition() != boundPos) return;
                holder.progressBar.setVisibility(View.GONE);
                if (bitmap != null) {
                    getCache().put(url, bitmap);
                    holder.imageView.setImageBitmap(bitmap);
                } else {
                    holder.error.setVisibility(View.VISIBLE);
                }
            });
        }

        @Override
        public int getItemCount() {
            return urls.size();
        }

        class VH extends RecyclerView.ViewHolder {
            ZoomImageView imageView;
            ProgressBar progressBar;
            TextView error;

            VH(View itemView, ZoomImageView iv, ProgressBar pb, TextView err) {
                super(itemView);
                this.imageView = iv;
                this.progressBar = pb;
                this.error = err;
            }
        }
    }

    // ============================================================
    // 图片下载
    // ============================================================

    private interface LoadCallback {
        void onLoaded(Bitmap bitmap);
    }

    private static void loadImage(String urlStr, LoadCallback callback) {
        executor.execute(() -> {
            Bitmap bitmap = null;
            HttpURLConnection conn = null;
            InputStream is = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestMethod("GET");
                conn.connect();
                is = conn.getInputStream();
                bitmap = BitmapFactory.decodeStream(is);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                try { if (is != null) is.close(); } catch (Exception ignored) {}
                if (conn != null) conn.disconnect();
            }
            final Bitmap result = bitmap;
            mainHandler.post(() -> callback.onLoaded(result));
        });
    }

    private static LruCache<String, Bitmap> getCache() {
        if (bitmapCache == null) {
            int maxMemory = (int) (Runtime.getRuntime().maxMemory() / 1024);
            bitmapCache = new LruCache<String, Bitmap>(maxMemory / 4) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount() / 1024;
                }
            };
        }
        return bitmapCache;
    }
}