package mr.x.edithelper;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.ReplacementSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.util.LruCache;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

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
 * 网络富文本渲染助手（图片 + 文本样式 + 图片/链接点击回调）
 *
 * 支持标记：
 *   [b]文字[/b]  [i]文字[/i]  [u]文字[/u]  [s]文字[/s]
 *   [color=#FF0000]文字[/color]  [bg=#FFFF00]文字[/bg]
 *   [size=20]文字[/size]  [h1]~[h6]文字[/hN]
 *   [a=url]文字[/a]  [code]文字[/code]
 *   [https://图片直链]
 *
 * 用法：
 * <pre>
 * String content = "测试[b]加粗[/b]\n[https://img.cdn1.vip/i/xxx.webp]";
 * List&lt;String&gt; urls = NetworkImageSpanHelper.getImageUrls(content);
 *
 * NetworkImageSpanHelper.with(this, content, findViewById(R.id.wb1))
 *         .placeholder(R.mipmap.i)
 *         .errorPlaceholder(R.mipmap.i)
 *         .onImageClickIndexed((i, url) -&gt; ImagePreviewActivity.start(this, urls, i))
 *         .onLinkClick(url -&gt; startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))))
 *         .render();
 * </pre>
 */
public class RichRenderHelper {

    private static final Pattern IMAGE_PATTERN = Pattern.compile("\\[(https?://[^\\]]+)\\]");
    private static final char IMG_PLACEHOLDER = '\uFFFC';

    private static final String[] LITERAL_MARKS = {
            "[b]", "[/b]", "[i]", "[/i]", "[u]", "[/u]", "[s]", "[/s]",
            "[/color]", "[/bg]", "[/size]",
            "[h1]", "[/h1]", "[h2]", "[/h2]", "[h3]", "[/h3]",
            "[h4]", "[/h4]", "[h5]", "[/h5]", "[h6]", "[/h6]",
            "[/a]", "[code]", "[/code]",
            "[ul]", "[/ul]", "[ol]", "[/ol]", "[li]", "[/li]", "[/align]"
    };

    private static final Pattern PARAM_MARKS = Pattern.compile(
            "\\[(?:color=[^\\]]+|bg=[^\\]]+|size=[^\\]]+|a=[^\\]]+|align=[^\\]]+)\\]");

    private static final Pattern PAIR_B = Pattern.compile("\\[b\\](.*?)\\[/b\\]", Pattern.DOTALL);
    private static final Pattern PAIR_I = Pattern.compile("\\[i\\](.*?)\\[/i\\]", Pattern.DOTALL);
    private static final Pattern PAIR_U = Pattern.compile("\\[u\\](.*?)\\[/u\\]", Pattern.DOTALL);
    private static final Pattern PAIR_S = Pattern.compile("\\[s\\](.*?)\\[/s\\]", Pattern.DOTALL);
    private static final Pattern PAIR_COLOR = Pattern.compile(
            "\\[color=(#[0-9a-fA-F]{6,8})\\](.*?)\\[/color\\]", Pattern.DOTALL);
    private static final Pattern PAIR_BG = Pattern.compile(
            "\\[bg=(#[0-9a-fA-F]{6,8})\\](.*?)\\[/bg\\]", Pattern.DOTALL);
    private static final Pattern PAIR_SIZE = Pattern.compile(
            "\\[size=(\\d+(?:\\.\\d+)?)\\](.*?)\\[/size\\]", Pattern.DOTALL);
    private static final Pattern[] PAIR_H = {
            Pattern.compile("\\[h1\\](.*?)\\[/h1\\]", Pattern.DOTALL),
            Pattern.compile("\\[h2\\](.*?)\\[/h2\\]", Pattern.DOTALL),
            Pattern.compile("\\[h3\\](.*?)\\[/h3\\]", Pattern.DOTALL),
            Pattern.compile("\\[h4\\](.*?)\\[/h4\\]", Pattern.DOTALL),
            Pattern.compile("\\[h5\\](.*?)\\[/h5\\]", Pattern.DOTALL),
            Pattern.compile("\\[h6\\](.*?)\\[/h6\\]", Pattern.DOTALL)
    };
    private static final Pattern PAIR_LINK = Pattern.compile(
            "\\[a=([^\\]]+)\\](.*?)\\[/a\\]", Pattern.DOTALL);
    private static final Pattern PAIR_CODE = Pattern.compile(
            "\\[code\\](.*?)\\[/code\\]", Pattern.DOTALL);

    private static final float[] H_SIZES = {2.0f, 1.75f, 1.5f, 1.25f, 1.1f, 1.0f};
    private static final int CODE_BG = 0xFFF2F2F2;
    private static final int CODE_FG = 0xFF333333;
    private static final int DEFAULT_LINK_COLOR = 0xFF1976D2;

    private static final ExecutorService executor = Executors.newFixedThreadPool(3);
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static volatile LruCache<String, Bitmap> bitmapCache;

    private static LruCache<String, Bitmap> getCache() {
        if (bitmapCache == null) {
            synchronized (RichRenderHelper.class) {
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
    // 图片链接提取
    // ============================================================

    public static List<String> getImageUrls(String content) {
        List<String> result = new ArrayList<>();
        if (content == null) return result;
        Matcher m = IMAGE_PATTERN.matcher(content);
        while (m.find()) {
            String url = m.group(1);
            if (url != null && !url.isEmpty()) result.add(url);
        }
        return result;
    }

    // ============================================================
    // 回调接口
    // ============================================================

    public interface OnImageClickListener { void onImageClick(String url); }
    public interface OnImageClickIndexedListener { void onImageClick(int index, String url); }
    public interface OnLinkClickListener { void onLinkClick(String url); }

    // ============================================================
    // 链式入口
    // ============================================================

    public static Builder with(Context context, String content, TextView textView) {
        return new Builder(context, content, textView);
    }

    public static class Builder {
        private final Context context;
        private final String content;
        private final TextView textView;
        private int placeholderRes = 0;
        private int errorPlaceholderRes = 0;
        private int linkColor = DEFAULT_LINK_COLOR;
        private OnImageClickListener imageClickListener;
        private OnImageClickIndexedListener imageClickIndexedListener;
        private OnLinkClickListener linkClickListener;

        Builder(Context context, String content, TextView textView) {
            this.context = context;
            this.content = content;
            this.textView = textView;
        }

        public Builder placeholder(int resId) { this.placeholderRes = resId; return this; }
        public Builder errorPlaceholder(int resId) { this.errorPlaceholderRes = resId; return this; }
        public Builder linkColor(int color) { this.linkColor = color; return this; }
        public Builder onImageClick(OnImageClickListener l) { this.imageClickListener = l; return this; }
        public Builder onImageClickIndexed(OnImageClickIndexedListener l) { this.imageClickIndexedListener = l; return this; }
        public Builder onLinkClick(OnLinkClickListener l) { this.linkClickListener = l; return this; }

        public void render() {
            RichRenderHelper.renderInternal(
                    context, content, textView, placeholderRes, errorPlaceholderRes,
                    imageClickListener, imageClickIndexedListener, linkClickListener,
                    linkColor, 0);
        }
    }

    // ============================================================
    // 内部实现
    // ============================================================

    private static void renderInternal(Context context, String content, TextView textView,
                                       int placeholderRes, int errorRes,
                                       OnImageClickListener clickListener,
                                       OnImageClickIndexedListener indexedListener,
                                       OnLinkClickListener linkListener, int linkColor,
                                       int retry) {
        if (context == null || content == null || textView == null) return;

        if (textView.getWidth() <= 0) {
            if (retry >= 10) return;
            textView.post(() -> renderInternal(context, content, textView, placeholderRes, errorRes,
                    clickListener, indexedListener, linkListener, linkColor, retry + 1));
            return;
        }

        final Context appContext = context.getApplicationContext();
        final int maxWidth = textView.getWidth()
                - textView.getPaddingLeft()
                - textView.getPaddingRight();

        // 1. 扫描图片位置
        List<int[]> positions = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        Matcher matcher = IMAGE_PATTERN.matcher(content);
        while (matcher.find()) {
            positions.add(new int[]{matcher.start(), matcher.end()});
            urls.add(matcher.group(1));
        }

        // 2. 替换图片为占位符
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

        // 3. 应用文本样式
        applyTextStyles(ssb, ssb.toString(), linkListener, linkColor);

        // 4. 图片位置先放本地占位图
        Bitmap localPlaceholder = placeholderRes != 0
                ? decodeLocalBitmap(appContext, placeholderRes, maxWidth)
                : null;
        if (localPlaceholder != null) {
            for (int p : placeholderPositions) {
                applyImageSpan(appContext, ssb, p, localPlaceholder, null, -1, null, null);
            }
        }

        // 5. 设置点击响应
        textView.setMovementMethod(LinkMovementMethod.getInstance());
        textView.setHighlightColor(Color.TRANSPARENT);
        textView.setText(ssb, TextView.BufferType.SPANNABLE);

        final Spannable renderedText = (Spannable) textView.getText();

        // 6. 逐张加载图片
        for (int i = 0; i < urls.size(); i++) {
            final String url = urls.get(i);
            final int pos = placeholderPositions[i];
            final int index = i;

            Bitmap cached = getCache().get(url);
            if (cached != null) {
                applyImageSpan(appContext, renderedText, pos,
                        scaleBitmap(cached, maxWidth), url, index, clickListener, indexedListener);
                refreshTextView(textView);
                continue;
            }

            loadImage(url, bitmap -> {
                if (bitmap != null) {
                    getCache().put(url, bitmap);
                    applyImageSpan(appContext, renderedText, pos,
                            scaleBitmap(bitmap, maxWidth), url, index, clickListener, indexedListener);
                } else {
                    int errId = errorRes != 0 ? errorRes : placeholderRes;
                    Bitmap errBmp = errId != 0
                            ? decodeLocalBitmap(appContext, errId, maxWidth) : null;
                    if (errBmp != null) {
                        applyImageSpan(appContext, renderedText, pos, errBmp, null, -1, null, null);
                    }
                }
                refreshTextView(textView);
            });
        }
    }

    private static void refreshTextView(TextView textView) {
        textView.requestLayout();
        textView.invalidate();
    }

    // ============================================================
    // 文本样式渲染
    // ============================================================

    private static void applyTextStyles(Spannable spannable, String text,
                                        OnLinkClickListener linkListener, int linkColor) {
        // 隐藏所有标记
        for (String mark : LITERAL_MARKS) {
            int idx = 0;
            while ((idx = text.indexOf(mark, idx)) >= 0) {
                spannable.setSpan(new HideMarkSpan(), idx, idx + mark.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                idx += mark.length();
            }
        }
        Matcher pm = PARAM_MARKS.matcher(text);
        while (pm.find()) {
            spannable.setSpan(new HideMarkSpan(), pm.start(), pm.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        // 粗体 / 斜体
        applyStyle(spannable, text, PAIR_B, Typeface.BOLD);
        applyStyle(spannable, text, PAIR_I, Typeface.ITALIC);

        // 下划线 / 删除线
        Matcher m = PAIR_U.matcher(text);
        while (m.find()) {
            int s = m.start(1), t = m.end(1);
            if (s < t) spannable.setSpan(new UnderlineSpan(), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        m = PAIR_S.matcher(text);
        while (m.find()) {
            int s = m.start(1), t = m.end(1);
            if (s < t) spannable.setSpan(new StrikethroughSpan(), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        // 颜色
        m = PAIR_COLOR.matcher(text);
        while (m.find()) {
            int s = m.start(2), t = m.end(2);
            if (s < t) spannable.setSpan(new ForegroundColorSpan(safeColor(m.group(1), 0xFF000000)),
                    s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        // 背景色
        m = PAIR_BG.matcher(text);
        while (m.find()) {
            int s = m.start(2), t = m.end(2);
            if (s < t) spannable.setSpan(new BackgroundColorSpan(safeColor(m.group(1), 0xFFFFF59D)),
                    s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        // 字号
        m = PAIR_SIZE.matcher(text);
        while (m.find()) {
            int s = m.start(2), t = m.end(2);
            try {
                int dp = (int) Float.parseFloat(m.group(1));
                if (s < t) spannable.setSpan(new AbsoluteSizeSpan(dp, true), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } catch (Exception ignored) {}
        }

        // 标题
        for (int i = 0; i < PAIR_H.length; i++) {
            Matcher hm = PAIR_H[i].matcher(text);
            while (hm.find()) {
                int s = hm.start(1), t = hm.end(1);
                if (s < t) {
                    spannable.setSpan(new RelativeSizeSpan(H_SIZES[i]), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    spannable.setSpan(new StyleSpan(Typeface.BOLD), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }

        // 超链接
        m = PAIR_LINK.matcher(text);
        while (m.find()) {
            String url = m.group(1);
            int s = m.start(2), t = m.end(2);
            if (s < t) {
                spannable.setSpan(new RichLinkSpan(url, linkListener, linkColor),
                        s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        // 代码块
        m = PAIR_CODE.matcher(text);
        while (m.find()) {
            int s = m.start(1), t = m.end(1);
            if (s < t) {
                spannable.setSpan(new TypefaceSpan("monospace"), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                spannable.setSpan(new BackgroundColorSpan(CODE_BG), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                spannable.setSpan(new ForegroundColorSpan(CODE_FG), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private static void applyStyle(Spannable spannable, String text, Pattern p, int typeface) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            int s = m.start(1), t = m.end(1);
            if (s < t) spannable.setSpan(new StyleSpan(typeface), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static int safeColor(String hex, int fallback) {
        try { return Color.parseColor(hex); } catch (Exception e) { return fallback; }
    }

    // ============================================================
    // 图片 Span
    // ============================================================

    private static void applyImageSpan(Context context, Spannable spannable, int pos,
                                       Bitmap bitmap, final String url, final int index,
                                       final OnImageClickListener clickListener,
                                       final OnImageClickIndexedListener indexedListener) {
        if (pos < 0 || pos + 1 > spannable.length()) return;

        int start = pos, end = pos + 1;

        ImageSpan[] oldImages = spannable.getSpans(start, end, ImageSpan.class);
        for (ImageSpan s : oldImages) spannable.removeSpan(s);

        ClickableSpan[] oldClicks = spannable.getSpans(start, end, ClickableSpan.class);
        for (ClickableSpan s : oldClicks) spannable.removeSpan(s);

        Drawable d = new BitmapDrawable(context.getResources(), bitmap);
        d.setBounds(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());

        spannable.setSpan(new ImageSpan(d, ImageSpan.ALIGN_BOTTOM), start, end,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        if (url != null && (clickListener != null || indexedListener != null)) {
            ClickableSpan clickSpan = new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    if (indexedListener != null) indexedListener.onImageClick(index, url);
                    if (clickListener != null) clickListener.onImageClick(url);
                }
                @Override
                public void updateDrawState(TextPaint ds) {}
            };
            spannable.setSpan(clickSpan, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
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
        } catch (Exception e) { return null; }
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

    private interface LoadCallback { void onLoaded(Bitmap bitmap); }

    // ============================================================
    // 自定义 Span
    // ============================================================

    private static class HideMarkSpan extends ReplacementSpan {
        @Override
        public int getSize(@NonNull Paint paint, CharSequence text, int start, int end,
                           @Nullable Paint.FontMetricsInt fm) {
            if (fm != null) {
                Paint.FontMetricsInt pf = paint.getFontMetricsInt();
                fm.ascent = pf.ascent;
                fm.descent = pf.descent;
                fm.top = pf.top;
                fm.bottom = pf.bottom;
            }
            return 0;
        }
        @Override
        public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int y, int bottom, @NonNull Paint paint) {}
    }

    private static class RichLinkSpan extends ClickableSpan {
        private final String url;
        private final OnLinkClickListener listener;
        private final int color;
        RichLinkSpan(String url, OnLinkClickListener l, int c) {
            this.url = url;
            this.listener = l;
            this.color = c;
        }
        @Override
        public void updateDrawState(@NonNull TextPaint ds) {
            ds.setColor(color);
            ds.setUnderlineText(true);
        }
        @Override
        public void onClick(@NonNull View widget) {
            if (listener != null && url != null) listener.onLinkClick(url);
        }
    }
}