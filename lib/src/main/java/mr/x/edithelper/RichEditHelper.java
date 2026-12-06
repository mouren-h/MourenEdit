package mr.x.edithelper;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.ReplacementSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.view.MotionEvent;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 富文本编辑器端助手（图片 + 文本样式）
 *
 * 底层存储格式：
 *   粗体     [b]文字[/b]
 *   斜体     [i]文字[/i]
 *   下划线   [u]文字[/u]
 *   删除线   [s]文字[/s]
 *   颜色     [color=#FF0000]文字[/color]
 *   背景色   [bg=#FFFF00]文字[/bg]
 *   字号     [size=20]文字[/size]        (单位 dp)
 *   标题     [h1]文字[/h1] ~ [h6]文字[/h6]
 *   超链接   [a=url]文字[/a]
 *   代码块   [code]文字[/code]
 *   图片     [图片本地路径]
 *
 * 显示效果：
 *   - 所有 [xxx] 标记 0 宽度隐藏（不可见）
 *   - 中间文字按标记应用对应样式
 *   - 图片为圆角缩略图（带删除角标）
 *   - 超链接只应用蓝色下划线样式，编辑器内不响应点击（避免影响正常编辑）
 */
public class RichEditHelper {

    private static final WeakHashMap<EditText, Boolean> WATCHER_MAP = new WeakHashMap<>();

    // 无参数标记（直接字面量隐藏）
    private static final String[] LITERAL_MARKS = {
            "[b]", "[/b]", "[i]", "[/i]", "[u]", "[/u]", "[s]", "[/s]",
            "[/color]", "[/bg]", "[/size]",
            "[h1]", "[/h1]", "[h2]", "[/h2]", "[h3]", "[/h3]",
            "[h4]", "[/h4]", "[h5]", "[/h5]", "[h6]", "[/h6]",
            "[/a]", "[code]", "[/code]",
            // 兼容旧数据
            "[ul]", "[/ul]", "[ol]", "[/ol]", "[li]", "[/li]", "[/align]"
    };

    // 带参数标记（正则隐藏）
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
    private static final int LINK_COLOR = 0xFF1976D2;

    // ============================================================
    // 初始化
    // ============================================================

    public static void init(EditText editText) {
        if (editText == null) return;
        if (WATCHER_MAP.containsKey(editText)) return;
        WATCHER_MAP.put(editText, Boolean.TRUE);

        editText.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                applyAllSpans(editText);
            }
        });
    }

    // ============================================================
    // 图片
    // ============================================================

    public static void insertImageAtCursor(Context context, EditText editText,
                                           String imagePath, int deleteIconResId) {
        if (context == null || imagePath == null || editText == null) return;
        init(editText);

        if (editText.getWidth() <= 0) {
            editText.post(() -> insertImageAtCursor(context, editText, imagePath, deleteIconResId));
            return;
        }

        Bitmap bitmap = BitmapFactory.decodeFile(imagePath);
        if (bitmap == null) return;

        int etWidth = editText.getWidth() - editText.getPaddingLeft() - editText.getPaddingRight();
        int imgWidth = bitmap.getWidth();
        int imgHeight = bitmap.getHeight();

        Bitmap scaledBitmap;
        if (imgWidth > etWidth) {
            float scale = (float) etWidth / imgWidth;
            scaledBitmap = Bitmap.createScaledBitmap(bitmap, etWidth, (int) (imgHeight * scale), true);
        } else {
            scaledBitmap = bitmap;
        }

        Bitmap finalBitmap = addDeleteMark(context, scaledBitmap, deleteIconResId);
        Drawable drawable = new BitmapDrawable(context.getResources(), finalBitmap);
        drawable.setBounds(0, 0, drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight());

        String tag = "[" + imagePath + "]";
        ImageSpan imageSpan = new ImageSpan(drawable, ImageSpan.ALIGN_BOTTOM);
        SpannableString spannable = new SpannableString(tag);
        spannable.setSpan(imageSpan, 0, spannable.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        int cursor = editText.getSelectionStart();
        if (cursor < 0) cursor = editText.getText().length();
        editText.getText().insert(cursor, spannable);

        enableImageDelete(context, editText, deleteIconResId);
    }

    private static Bitmap addDeleteMark(Context context, Bitmap original, int deleteIconResId) {
        int width = original.getWidth();
        int height = original.getHeight();
        Bitmap newBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(newBitmap);

        float radius = Math.min(width, height) / 16f;
        Paint paint = new Paint();
        paint.setAntiAlias(true);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(new RectF(0, 0, width, height), radius, radius, paint);

        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        canvas.drawBitmap(original, 0, 0, paint);

        Drawable deleteIcon = context.getResources().getDrawable(deleteIconResId, null);
        int iconSizePx = dpToPx(20);
        deleteIcon.setBounds(width - iconSizePx, 0, width, iconSizePx);
        deleteIcon.draw(canvas);
        return newBitmap;
    }

    private static void enableImageDelete(Context context, EditText editText, int deleteIconResId) {
        editText.setOnTouchListener((v, event) -> {
            if (event.getAction() != MotionEvent.ACTION_UP) return false;
            Editable editable = editText.getText();
            if (editable == null || editText.getLayout() == null) return false;

            int x = (int) event.getX() + editText.getScrollX() - editText.getTotalPaddingLeft();
            int y = (int) event.getY() + editText.getScrollY() - editText.getTotalPaddingTop();

            ImageSpan[] spans = editable.getSpans(0, editable.length(), ImageSpan.class);
            for (ImageSpan span : spans) {
                int spanStart = editable.getSpanStart(span);
                int spanEnd = editable.getSpanEnd(span);
                if (spanStart < 0 || spanEnd > editable.length() || spanStart >= spanEnd) continue;

                int line = editText.getLayout().getLineForOffset(spanStart);
                int spanTop = editText.getLayout().getLineTop(line);
                float spanLeft = editText.getLayout().getPrimaryHorizontal(spanStart);
                float spanRight = spanLeft + span.getDrawable().getBounds().width();

                int iconSize = dpToPx(20);
                Rect deleteRect = new Rect((int) spanRight - iconSize, spanTop,
                        (int) spanRight, spanTop + iconSize);

                if (deleteRect.contains(x, y)) {
                    editable.removeSpan(span);
                    editable.delete(spanStart, spanEnd);
                    return true;
                }
            }
            return false;
        });
    }

    private static int dpToPx(int dp) {
        return (int) (dp * Resources.getSystem().getDisplayMetrics().density);
    }

    // ============================================================
    // 统一应用样式
    // ============================================================

    private static void applyAllSpans(EditText editText) {
        if (editText == null) return;
        Editable e = editText.getText();
        if (e == null) return;

        clearStylingSpans(e);
        String text = e.toString();

        applyHideMarks(e, text);
        applyStylePair(e, text, PAIR_B, Typeface.BOLD);
        applyStylePair(e, text, PAIR_I, Typeface.ITALIC);
        applyUnderline(e, text);
        applyStrike(e, text);
        applyColor(e, text);
        applyBg(e, text);
        applySize(e, text);
        applyHeading(e, text);
        applyLink(e, text);
        applyCode(e, text);
    }

    private static void clearStylingSpans(Editable e) {
        Object[] spans = e.getSpans(0, e.length(), Object.class);
        for (Object span : spans) {
            if (span instanceof ImageSpan) continue; // 图片保留
            if (span instanceof HideMarkSpan
                    || span instanceof StyleSpan
                    || span instanceof ForegroundColorSpan
                    || span instanceof BackgroundColorSpan
                    || span instanceof AbsoluteSizeSpan
                    || span instanceof RelativeSizeSpan
                    || span instanceof StrikethroughSpan
                    || span instanceof UnderlineSpan
                    || span instanceof TypefaceSpan) {
                e.removeSpan(span);
            }
        }
    }

    private static void applyHideMarks(Editable e, String text) {
        for (String mark : LITERAL_MARKS) {
            int idx = 0;
            while ((idx = text.indexOf(mark, idx)) >= 0) {
                e.setSpan(new HideMarkSpan(), idx, idx + mark.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                idx += mark.length();
            }
        }
        Matcher m = PARAM_MARKS.matcher(text);
        while (m.find()) {
            e.setSpan(new HideMarkSpan(), m.start(), m.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static void applyStylePair(Editable e, String text, Pattern p, int typeface) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            int s = m.start(1), t = m.end(1);
            if (s < t) e.setSpan(new StyleSpan(typeface), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static void applyUnderline(Editable e, String text) {
        Matcher m = PAIR_U.matcher(text);
        while (m.find()) {
            int s = m.start(1), t = m.end(1);
            if (s < t) e.setSpan(new UnderlineSpan(), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static void applyStrike(Editable e, String text) {
        Matcher m = PAIR_S.matcher(text);
        while (m.find()) {
            int s = m.start(1), t = m.end(1);
            if (s < t) e.setSpan(new StrikethroughSpan(), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static void applyColor(Editable e, String text) {
        Matcher m = PAIR_COLOR.matcher(text);
        while (m.find()) {
            int s = m.start(2), t = m.end(2);
            if (s < t) e.setSpan(new ForegroundColorSpan(safeColor(m.group(1), 0xFF000000)),
                    s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static void applyBg(Editable e, String text) {
        Matcher m = PAIR_BG.matcher(text);
        while (m.find()) {
            int s = m.start(2), t = m.end(2);
            if (s < t) e.setSpan(new BackgroundColorSpan(safeColor(m.group(1), 0xFFFFF59D)),
                    s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static void applySize(Editable e, String text) {
        Matcher m = PAIR_SIZE.matcher(text);
        while (m.find()) {
            int s = m.start(2), t = m.end(2);
            try {
                int dp = (int) Float.parseFloat(m.group(1));
                if (s < t) e.setSpan(new AbsoluteSizeSpan(dp, true), s, t,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } catch (Exception ignored) {}
        }
    }

    private static void applyHeading(Editable e, String text) {
        for (int i = 0; i < PAIR_H.length; i++) {
            Matcher m = PAIR_H[i].matcher(text);
            while (m.find()) {
                int s = m.start(1), t = m.end(1);
                if (s < t) {
                    e.setSpan(new RelativeSizeSpan(H_SIZES[i]), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    e.setSpan(new StyleSpan(Typeface.BOLD), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
    }

    /** 编辑器内超链接只应用纯样式（蓝色下划线），不响应点击 */
    private static void applyLink(Editable e, String text) {
        Matcher m = PAIR_LINK.matcher(text);
        while (m.find()) {
            int s = m.start(2), t = m.end(2);
            if (s < t) {
                e.setSpan(new ForegroundColorSpan(LINK_COLOR), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                e.setSpan(new UnderlineSpan(), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private static void applyCode(Editable e, String text) {
        Matcher m = PAIR_CODE.matcher(text);
        while (m.find()) {
            int s = m.start(1), t = m.end(1);
            if (s < t) {
                e.setSpan(new TypefaceSpan("monospace"), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                e.setSpan(new BackgroundColorSpan(CODE_BG), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                e.setSpan(new ForegroundColorSpan(CODE_FG), s, t, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private static int safeColor(String hex, int fallback) {
        try { return Color.parseColor(hex); } catch (Exception e) { return fallback; }
    }

    // ============================================================
    // 通用 toggle / wrap
    // ============================================================

    private static void togglePair(EditText editText, String open, String close) {
        if (editText == null) return;
        init(editText);
        int start = editText.getSelectionStart();
        int end = editText.getSelectionEnd();
        if (start > end) { int t = start; start = end; end = t; }
        Editable e = editText.getText();
        if (e == null) return;

        if (start == end) {
            e.insert(start, open + close);
            editText.setSelection(start + open.length());
            return;
        }

        String selected = e.subSequence(start, end).toString();

        if (selected.length() > open.length() + close.length()
                && selected.startsWith(open) && selected.endsWith(close)) {
            String inner = selected.substring(open.length(), selected.length() - close.length());
            e.replace(start, end, inner);
            editText.setSelection(start, start + inner.length());
            return;
        }

        if (start >= open.length() && end + close.length() <= e.length()) {
            String before = e.subSequence(start - open.length(), start).toString();
            String after = e.subSequence(end, end + close.length()).toString();
            if (open.equals(before) && close.equals(after)) {
                e.delete(end, end + close.length());
                e.delete(start - open.length(), start);
                int ns = start - open.length();
                editText.setSelection(ns, ns + selected.length());
                return;
            }
        }

        String full = open + selected + close;
        e.replace(start, end, full);
        editText.setSelection(start, start + full.length());
    }

    private static void togglePairWithArg(EditText editText, String tag, String arg) {
        if (editText == null) return;
        init(editText);
        int start = editText.getSelectionStart();
        int end = editText.getSelectionEnd();
        if (start > end) { int t = start; start = end; end = t; }
        Editable e = editText.getText();
        if (e == null) return;

        String openTag = "[" + tag + "=" + arg + "]";
        String closeTag = "[/" + tag + "]";

        if (start == end) {
            e.insert(start, openTag + closeTag);
            editText.setSelection(start + openTag.length());
            return;
        }

        String selected = e.subSequence(start, end).toString();

        Pattern openP = Pattern.compile("\\[" + Pattern.quote(tag) + "=([^\\]]+)\\]");
        Matcher om = openP.matcher(selected);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        String foundArg = null;
        while (om.find()) {
            sb.append(selected, last, om.start());
            last = om.end();
            if (foundArg == null) foundArg = om.group(1);
        }
        sb.append(selected, last, selected.length());
        String clean = sb.toString().replace(closeTag, "");
        boolean hasSameTag = !clean.equals(selected);

        if (hasSameTag && arg.equals(foundArg)) {
            e.replace(start, end, clean);
            editText.setSelection(start, start + clean.length());
            return;
        }

        String full = openTag + clean + closeTag;
        e.replace(start, end, full);
        editText.setSelection(start, start + full.length());
    }

    private static void wrapSelection(EditText editText, String open, String close) {
        if (editText == null) return;
        init(editText);
        int start = editText.getSelectionStart();
        int end = editText.getSelectionEnd();
        if (start > end) { int t = start; start = end; end = t; }
        Editable e = editText.getText();
        if (e == null) return;

        if (start == end) {
            e.insert(start, open + close);
            editText.setSelection(start + open.length());
            return;
        }
        String selected = e.subSequence(start, end).toString();
        String full = open + selected + close;
        e.replace(start, end, full);
        editText.setSelection(start, start + full.length());
    }

    // ============================================================
    // 对外 API
    // ============================================================

    public static void toggleBoldSelection(EditText editText) { togglePair(editText, "[b]", "[/b]"); }
    public static void toggleItalicSelection(EditText editText) { togglePair(editText, "[i]", "[/i]"); }
    public static void toggleUnderlineSelection(EditText editText) { togglePair(editText, "[u]", "[/u]"); }
    public static void toggleStrikeSelection(EditText editText) { togglePair(editText, "[s]", "[/s]"); }
    public static void toggleColorSelection(EditText editText, String hex) { togglePairWithArg(editText, "color", hex); }
    public static void toggleBgSelection(EditText editText, String hex) { togglePairWithArg(editText, "bg", hex); }
    public static void toggleSizeSelection(EditText editText, int sizeDp) { togglePairWithArg(editText, "size", String.valueOf(sizeDp)); }
    public static void toggleLinkSelection(EditText editText, String url) { togglePairWithArg(editText, "a", url); }
    public static void toggleCodeSelection(EditText editText) { togglePair(editText, "[code]", "[/code]"); }

    public static void setHeading(EditText editText, int level) {
        if (editText == null) return;
        init(editText);
        removePattern(editText, "\\[/?h[1-6]\\]");
        if (level < 1 || level > 6) return;
        wrapSelection(editText, "[h" + level + "]", "[/h" + level + "]");
    }

    public static void insertBoldAtCursor(Context context, EditText editText, String text) {
        insertWrapped(editText, "[b]", "[/b]", text);
    }
    public static void insertItalicAtCursor(Context context, EditText editText, String text) {
        insertWrapped(editText, "[i]", "[/i]", text);
    }
    public static void insertCodeAtCursor(Context context, EditText editText, String text) {
        insertWrapped(editText, "[code]", "[/code]", text);
    }
    public static void insertLinkAtCursor(Context context, EditText editText, String url, String text) {
        if (editText == null || url == null) return;
        init(editText);
        String inner = (text == null || text.isEmpty()) ? url : text;
        String marked = "[a=" + url + "]" + inner + "[/a]";
        int cursor = editText.getSelectionStart();
        if (cursor < 0) cursor = editText.getText().length();
        editText.getText().insert(cursor, marked);
        editText.setSelection(Math.min(cursor + marked.length(), editText.getText().length()));
    }

    private static void insertWrapped(EditText editText, String open, String close, String text) {
        if (editText == null || text == null || text.isEmpty()) return;
        init(editText);
        String marked = open + text + close;
        int cursor = editText.getSelectionStart();
        if (cursor < 0) cursor = editText.getText().length();
        editText.getText().insert(cursor, marked);
        editText.setSelection(Math.min(cursor + marked.length(), editText.getText().length()));
    }

    private static void removePattern(EditText editText, String regex) {
        Editable e = editText.getText();
        if (e == null) return;
        Pattern p = Pattern.compile(regex);
        Matcher m;
        while ((m = p.matcher(e.toString())).find()) e.delete(m.start(), m.end());
    }

    // ============================================================
    // 隐藏标记 Span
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

    // ============================================================
    // 获取内容
    // ============================================================

    public static String getContent(EditText editText) {
        if (editText == null) return "";
        Editable editable = editText.getText();
        if (editable == null) return "";
        return editable.toString();
    }

    public static List<String> getAllImagePaths(EditText editText) {
        List<String> result = new ArrayList<>();
        if (editText == null) return result;
        Editable editable = editText.getText();
        if (editable == null) return result;

        ImageSpan[] spans = editable.getSpans(0, editable.length(), ImageSpan.class);
        for (ImageSpan span : spans) {
            int s = editable.getSpanStart(span);
            int t = editable.getSpanEnd(span);
            if (s < 0 || t > editable.length() || s >= t) continue;
            String text = editable.subSequence(s, t).toString();
            if (text.length() > 2 && text.startsWith("[") && text.endsWith("]")) {
                String path = text.substring(1, text.length() - 1);
                if (!path.isEmpty() && !result.contains(path)) result.add(path);
            }
        }
        return result;
    }
}