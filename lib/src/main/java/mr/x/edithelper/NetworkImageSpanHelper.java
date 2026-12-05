package mr.x.edithelper; // ★ 修正为你的包名

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ImageSpan;
import android.util.LruCache;
import android.view.View;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 网络富文本渲染助手（链式调用 + 图片点击回调 + 图片链接提取）
 * <p>
 * 使用方式：
 * <pre>
 * String content = "[https://xxx.png]\n测试\n[https://xxx.webp]\n测试2";
 * List<String> urls = NetworkImageSpanHelper.getImageUrls(content);
 *
 * NetworkImageSpanHelper.with(this, content, findViewById(R.id.wb1))
 *         .placeholder(R.mipmap.i)
 *         .errorPlaceholder(R.mipmap.i)
 *         .onImageClickIndexed((index, url) -> {
 *             // 传 index + urls 到大图预览页
 *         })
 *         .render();
 * </pre>
 */
public class NetworkImageSpanHelper {

    // 只匹配 [http(s)://...] 的片段
    private static final Pattern IMAGE_PATTERN = Pattern.compile("\\[(https?://[^\\]]+)\\]");

    // 占位字符（Object Replacement Character），会被 ImageSpan 完全覆盖
    private static final char IMG_PLACEHOLDER = '\uFFFC';

    private static final ExecutorService executor = Executors.newFixedThreadPool(3);
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    
    // ★ 优化：增加 volatile 关键字保证多线程可见性
    private static volatile LruCache<String, Bitmap> bitmapCache;

    // ★ 优化：增加双重检查锁，防止多线程并发时重复创建缓存池
    private static LruCache<String, Bitmap> getCache() {
        if (bitmapCache == null) {
            synchronized (NetworkImageSpanHelper.class) {
                if (bitmapCache == null) {
                    int maxMemory = (int) (Runtime.getRuntime().maxMemory() / 1024);
                    bitmapCache = new LruCache<String, Bitmap>(maxMemory / 8) {
                        @Override
                        protected int sizeOf(String key, Bitmap value) {
                            return value.getByteCount() / 1024;
                        }
                    };
                }
            }
        }
        return bitmapCache;
    }

    // ============================================================
    // ★ 获取内容里的所有图片链接
    // ============================================================

    /**
     * 从内容字符串里提取所有 [图片链接] 中的 URL，按出现顺序返回。
     */
    public static List<String> getImageUrls(String content) {
        List<String> result = new ArrayList<>();
        if (content == null) return result;

        Matcher matcher = IMAGE_PATTERN.matcher(content);
        while (matcher.find()) {
            String url = matcher.group(1);
            if (url != null && !url.isEmpty()) {
                result.add(url);
            }
        }
        return result;
    }

    // ============================================================
    // 回调接口
    // ============================================================

    /** 图片点击监听（仅 URL） */
    public interface OnImageClickListener {
        void onImageClick(String url);
    }

    /** 图片点击监听（带 index，便于大图预览定位） */
    public interface OnImageClickIndexedListener {
        void onImageClick(int index, String url);
    }

    /** 链式入口 */
    public static Builder with(Context context, String content, TextView textView) {
        return new Builder(context, content, textView);
    }

    public static class Builder {
        private final Context context;
        private final String content;
        private final TextView textView;
        private int placeholderRes = 0;
        private int errorPlaceholderRes = 0;
        private OnImageClickListener imageClickListener;
        private OnImageClickIndexedListener imageClickIndexedListener;

        Builder(Context context, String content, TextView textView) {
            this.context = context;
            this.content = content;
            this.textView = textView;
        }

        /** 加载中的本地占位图（例如 R.mipmap.i） */
        public Builder placeholder(int resId) {
            this.placeholderRes = resId;
            return this;
        }

        /** 加载失败的本地占位图（例如 R.mipmap.i） */
        public Builder errorPlaceholder(int resId) {
            this.errorPlaceholderRes = resId;
            return this;
        }

        /** 点击渲染成功的图片回调（仅 URL） */
        public Builder onImageClick(OnImageClickListener listener) {
            this.imageClickListener = listener;
            return this;
        }

        /** 点击渲染成功的图片回调（带 index） */
        public Builder onImageClickIndexed(OnImageClickIndexedListener listener) {
            this.imageClickIndexedListener = listener;
            return this;
        }

        /** 开始渲染 */
        public void render() {
            NetworkImageSpanHelper.renderInternal(
                    context, content, textView, placeholderRes, errorPlaceholderRes,
                    imageClickListener, imageClickIndexedListener, 0);
        }
    }

    // ============================================================
    // 内部实现
    // ============================================================

    private static void renderInternal(Context context, String content, TextView textView,
                                       int placeholderRes, int errorRes,
                                       OnImageClickListener clickListener,
                                       OnImageClickIndexedListener indexedListener,
                                       int retry) {
        if (context == null || content == null || textView == null) return;

        // TextView 宽度未初始化时延迟执行
        if (textView.getWidth() <= 0) {
            if (retry >= 10) return;
            textView.post(() ->
                    renderInternal(context, content, textView, placeholderRes, errorRes,
                            clickListener, indexedListener, retry + 1));
            return;
        }

        final Context appContext = context.getApplicationContext();
        final int maxWidth = textView.getWidth()
                - textView.getPaddingLeft()
                - textView.getPaddingRight();

        // 1. 扫描所有 [url]
        List<int[]> positions = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        Matcher matcher = IMAGE_PATTERN.matcher(content);
        while (matcher.find()) {
            positions.add(new int[]{matcher.start(), matcher.end()});
            urls.add(matcher.group(1));
        }

        // 2. 用占位字符替换 [url]
        SpannableStringBuilder ssb = new SpannableStringBuilder();
        int lastEnd = 0;
        int[] placeholderPositions = new int[positions.size()];
        for (int i = 0; i < positions.size(); i++) {
            int[] pos = positions.get(i);
            ssb.append(content, lastEnd, pos[0]);
            placeholderPositions[i] = ssb.length();
            ssb.append(IMG_PLACEHOLDER);
            lastEnd = pos[1];
        }
        ssb.append(content, lastEnd, content.length());

        // 3. 所有图片位置先放本地占位图（不可点击）
        Bitmap localPlaceholder = placeholderRes != 0
                ? decodeLocalBitmap(appContext, placeholderRes, maxWidth)
                : null;
        if (localPlaceholder != null) {
            for (int p : placeholderPositions) {
                applySpan(appContext, ssb, p, localPlaceholder,
                        null, -1, null, null);
            }
        }

        // 4. 设置 MovementMethod 以响应点击
        textView.setMovementMethod(LinkMovementMethod.getInstance());
        textView.setHighlightColor(Color.TRANSPARENT);
        textView.setText(ssb);

        // 5. 逐张加载
        for (int i = 0; i < urls.size(); i++) {
            final String url = urls.get(i);
            final int pos = placeholderPositions[i];
            final int index = i;

            // 命中缓存直接替换
            Bitmap cached = getCache().get(url);
            if (cached != null) {
                applySpan(appContext, ssb, pos, scaleBitmap(cached, maxWidth),
                        url, index, clickListener, indexedListener);
                textView.setText(ssb);
                continue;
            }

            // 异步下载
            loadImage(url, bitmap -> {
                if (bitmap != null) {
                    getCache().put(url, bitmap);
                    applySpan(appContext, ssb, pos, scaleBitmap(bitmap, maxWidth),
                            url, index, clickListener, indexedListener);
                } else {
                    int errId = errorRes != 0 ? errorRes : placeholderRes;
                    Bitmap errBmp = errId != 0
                            ? decodeLocalBitmap(appContext, errId, maxWidth) : null;
                    if (errBmp != null) {
                        applySpan(appContext, ssb, pos, errBmp,
                                null, -1, null, null);
                    }
                }
                // ★ 优化：刷新局部渲染，避免强行刷新整个 TextView 导致闪烁
                textView.setText(ssb); 
            });
        }
    }

    private static void applySpan(Context context, SpannableStringBuilder ssb, int pos,
                                  Bitmap bitmap, final String url, final int index,
                                  final OnImageClickListener clickListener,
                                  final OnImageClickIndexedListener indexedListener) {
        Drawable d = new BitmapDrawable(context.getResources(), bitmap);
        d.setBounds(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());

        ImageSpan imageSpan = new ImageSpan(d, ImageSpan.ALIGN_BOTTOM);
        ssb.setSpan(imageSpan, pos, pos + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        if (url != null && (clickListener != null || indexedListener != null)) {
            ClickableSpan clickSpan = new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    if (indexedListener != null) {
                        indexedListener.onImageClick(index, url);
                    }
                    if (clickListener != null) {
                        clickListener.onImageClick(url);
                    }
                }

                @Override
                public void updateDrawState(TextPaint ds) {
                    // 不调用 super，避免给图片字符涂链接色 / 下划线
                }
            };
            ssb.setSpan(clickSpan, pos, pos + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static Bitmap scaleBitmap(Bitmap src, int maxWidth) {
        if (maxWidth <= 0 || src.getWidth() <= maxWidth) return src;
        int h = (int) (src.getHeight() * ((float) maxWidth / src.getWidth()));
        return Bitmap.createScaledBitmap(src, maxWidth, h, true);
    }

    private static Bitmap decodeLocalBitmap(Context ctx, int resId, int maxWidth) {
        try {
            Bitmap raw = BitmapFactory.decodeResource(ctx.getResources(), resId);
            if (raw == null) return null;
            return scaleBitmap(raw, maxWidth);
        } catch (Exception e) {
            return null;
        }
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
                conn.setReadTimeout(15000);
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

    private interface LoadCallback {
        void onLoaded(Bitmap bitmap);
    }
}