package mr.x.edithelper; // ★ 修改为你的真实包名

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ImageSpan;
import android.view.MotionEvent;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.List;

public class RichImageSpanHelper {

    /**
     * 插入图片（带自定义删除图标）
     *
     * @param context   上下文
     * @param editText  目标 EditText
     * @param imagePath 真实图片路径
     * @param deleteIconResId 删除图标的资源ID (★ 必须由外部传入，不能写死 R.mipmap.error)
     */
    public static void insertImageAtCursor(Context context, EditText editText, String imagePath, int deleteIconResId) {
        if (context == null || imagePath == null || editText == null) return;

        // EditText 宽度未初始化时延迟执行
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

        // 添加自定义删除图标并圆角化
        Bitmap finalBitmap = addDeleteMark(context, scaledBitmap, deleteIconResId);

        Drawable drawable = new BitmapDrawable(context.getResources(), finalBitmap);
        drawable.setBounds(0, 0, drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight());

        // 唯一标识：方括号包裹真实图片路径
        String tag = "[" + imagePath + "]";
        ImageSpan imageSpan = new ImageSpan(drawable, ImageSpan.ALIGN_BOTTOM);

        SpannableString spannable = new SpannableString(tag);
        spannable.setSpan(imageSpan, 0, spannable.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

        // 插入图片
        int cursor = editText.getSelectionStart();
        if (cursor < 0) cursor = editText.getText().length();
        Editable editable = editText.getText();
        editable.insert(cursor, spannable);

        // 设置点击删除
        enableImageDelete(context, editText, deleteIconResId);
    }

    /**
     * 圆角化图片并添加删除按钮
     */
    private static Bitmap addDeleteMark(Context context, Bitmap original, int deleteIconResId) {
        int width = original.getWidth();
        int height = original.getHeight();

        Bitmap newBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(newBitmap);

        // 圆角效果
        float radius = Math.min(width, height) / 16f;
        Paint paint = new Paint();
        paint.setAntiAlias(true);
        paint.setColor(Color.WHITE); // 背景色
        canvas.drawRoundRect(new RectF(0, 0, width, height), radius, radius, paint);

        // 绘制原图到圆角区域
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        canvas.drawBitmap(original, 0, 0, paint);

        // ★ 修复：不再写死 R.mipmap.error，而是使用外部传入的 iconId
        Drawable deleteIcon = context.getResources().getDrawable(deleteIconResId, null);
        int iconSizePx = dpToPx(20);
        deleteIcon.setBounds(width - iconSizePx, 0, width, iconSizePx);
        deleteIcon.draw(canvas);

        return newBitmap;
    }

    /**
     * 启用点击删除逻辑
     */
    private static void enableImageDelete(Context context, EditText editText, int deleteIconResId) {
        // ★ 避免覆盖用户可能设置的其他 OnTouchListener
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
        return (int) (dp * android.content.res.Resources.getSystem().getDisplayMetrics().density);
    }

    // ============================================================
    // ★ 对外获取内容的方法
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
            int start = editable.getSpanStart(span);
            int end = editable.getSpanEnd(span);
            if (start < 0 || end > editable.length() || start >= end) continue;

            String text = editable.subSequence(start, end).toString();
            if (text.length() > 2 && text.startsWith("[") && text.endsWith("]")) {
                String path = text.substring(1, text.length() - 1);
                if (!path.isEmpty() && !result.contains(path)) {
                    result.add(path);
                }
            }
        }
        return result;
    }
}