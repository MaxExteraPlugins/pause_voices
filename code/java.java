package com.exteraplugins.send_pause;

import android.app.Dialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

public class Main {
    private static final String TAG = "SendPause";
    private static volatile boolean loaded = false;
    private static volatile boolean enabled = true;
    private static final Set<Long> pausedIds = Collections.newSetFromMap(new ConcurrentHashMap<Long, Boolean>());
    private static final List<XC_MethodHook.Unhook> hooks = new ArrayList<XC_MethodHook.Unhook>();
    private static final Map<String, Method> zeroArgCache = new ConcurrentHashMap<String, Method>();

    private static Class<?> moClass;
    private static volatile int cachedMaxAccounts = -1;
    private static Method cachedDpMethod;
    private static boolean dpMethodChecked = false;
    private static Method cachedThemeGetColorInt;
    private static int cachedThemeOutSendKey = Integer.MIN_VALUE;
    private static Method cachedThemeGetColorStr;
    private static boolean themeChecked = false;
    private static Paint overlayFillPaint;
    private static Paint overlayStrokePaint;
    private static Paint overlayIconPaint;
    private static Path overlayPath;
    private static float overlayDensity = -1f;
    private static Method cachedIsDarkMethod;
    private static boolean isDarkMethodChecked = false;
    private static M3Palette cachedOverlayPalette;
    private static boolean cachedOverlayDark = false;
    private static long cachedOverlayTs = 0L;

    private static int maxAccountCount() {
        int c = cachedMaxAccounts;
        if (c > 0) return c;
        try {
            Class<?> uc = Class.forName("org.telegram.messenger.UserConfig");
            Field f = uc.getField("MAX_ACCOUNT_COUNT");
            c = f.getInt(null);
            if (c > 0) {
                cachedMaxAccounts = c;
                return c;
            }
        } catch (Throwable t) {}
        cachedMaxAccounts = 4;
        return 4;
    }

    // ============================================================
// lifecycle (called from Python)
// ============================================================

    private static Object findMo(long id) {
        int maxAcc = maxAccountCount();
        for (int a = 0; a < maxAcc; a++) {
            Object smh = getSmh(a);
            if (smh == null) continue;
            try {
                Field f = findField(smh.getClass(), "delayedMessages");
                if (f != null) {
                    Object map = f.get(smh);
                    if (map instanceof Map) {
                        for (Object e0 : ((Map<?, ?>) map).entrySet()) {
                            Object v = ((Map.Entry<?, ?>) e0).getValue();
                            if (v instanceof ArrayList) {
                                for (Object cand : (ArrayList<?>) v) {
                                    Object obj = gf(cand, "obj");
                                    if (obj != null && msgId(obj) == id) return obj;
                                }
                            }
                        }
                    }
                }
                Field fs = findField(smh.getClass(), "sendingMessages");
                if (fs != null) {
                    Object sm = fs.get(smh);
                    if (sm instanceof Map) {
                        for (Object e0 : ((Map<?, ?>) sm).entrySet()) {
                            Object msg = ((Map.Entry<?, ?>) e0).getValue();
                            if (msg != null && msgId(msg) == id) return msg;
                        }
                    } else if (sm instanceof android.util.SparseArray) {
                        android.util.SparseArray<?> sa = (android.util.SparseArray<?>) sm;
                        for (int i = 0; i < sa.size(); i++) {
                            Object msg = sa.valueAt(i);
                            if (msg != null && msgId(msg) == id) return msg;
                        }
                    }
                }
                Field fu = findField(smh.getClass(), "unsentMessages");
                if (fu != null) {
                    Object sm = fu.get(smh);
                    if (sm instanceof android.util.SparseArray) {
                        android.util.SparseArray<?> sa = (android.util.SparseArray<?>) sm;
                        for (int i = 0; i < sa.size(); i++) {
                            Object msg = sa.valueAt(i);
                            if (msg != null && msgId(msg) == id) return msg;
                        }
                    }
                }
            } catch (Throwable t) {}
        }
        return null;
    }

    private static void showPauseDialogJava(final Object moParam, final long id, final boolean inDelay, final int account) {
        if (mainHandler == null) mainHandler = new Handler(android.os.Looper.getMainLooper());
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Object mo = moParam != null ? moParam : findMo(id);
                    android.app.Activity activity = findTopChatActivity(account);
                    if (activity == null) {
                        log("showPauseDialogJava: no activity");
                        return;
                    }
                    String title;
                    if (mo != null) {
                        if (boolOf(mo, "isVoice")) title = "Голосовое сообщение";
                        else if (boolOf(mo, "isRoundVideo")) title = "Видеосообщение";
                        else if (boolOf(mo, "isVideo")) title = "Видео";
                        else title = "Сообщение";
                    } else {
                        title = "Сообщение";
                    }
                    final Object finalMo = mo;
                    final String[] items = new String[]{"Отменить", "Сохранить", "Пауза", "Отправить"};
                    showCustomActionDialog(activity, title, items, new ActionDialogCallback() {
                        @Override
                        public void onChoice(String choice) {
                            if (choice.equals("Отменить")) {
                                standardCancel(finalMo, id, false);
                            } else if (choice.equals("Сохранить")) {
                                if (finalMo != null) saveToDownloads(finalMo, true, null);
                                if (finalMo != null) setPause(finalMo, id);
                                else setPause(id);
                            } else if (choice.equals("Пауза")) {
                                if (finalMo != null) setPause(finalMo, id);
                                else setPause(id);
                            } else if (choice.equals("Отправить")) {
                                if (finalMo != null) resumeAfterDialog(finalMo, id, true);
                                else resumeAfterDialog(id, true);
                            }
                        }

                        @Override
                        public void onDismissedWithoutChoice() {
                            if (finalMo != null) resumeAfterDialog(finalMo, id, inDelay);
                            else resumeAfterDialog(id, inDelay);
                        }
                    });
                } catch (Throwable t) {
                    log("showPauseDialogJava: " + t);
                }
            }
        });
    }

    private static void showPauseDialogPausedJava(final Object moParam, final long id, final int account) {
        if (mainHandler == null) mainHandler = new Handler(android.os.Looper.getMainLooper());
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Object mo = moParam != null ? moParam : findMo(id);
                    android.app.Activity activity = findTopChatActivity(account);
                    if (activity == null) {
                        log("showPauseDialogPausedJava: no activity");
                        return;
                    }
                    String title;
                    if (mo != null) {
                        if (boolOf(mo, "isVoice")) title = "Голосовое сообщение (на паузе)";
                        else if (boolOf(mo, "isRoundVideo")) title = "Видеосообщение (на паузе)";
                        else if (boolOf(mo, "isVideo")) title = "Видео (на паузе)";
                        else title = "Сообщение (на паузе)";
                    } else {
                        title = "Сообщение (на паузе)";
                    }
                    final Object finalMo = mo;
                    final String[] items = new String[]{"Отменить", "Сохранить", "Продолжить", "Отправить"};
                    showCustomActionDialog(activity, title, items, new ActionDialogCallback() {
                        @Override
                        public void onChoice(String choice) {
                            if (choice.equals("Отменить")) {
                                standardCancel(finalMo, id, false);
                            } else if (choice.equals("Сохранить")) {
                                if (finalMo != null) saveToDownloads(finalMo, true, null);
                            } else if (choice.equals("Продолжить")) {
                                if (finalMo != null) resumeAfterDialog(finalMo, id, false);
                                else resumeAfterDialog(id, false);
                            } else if (choice.equals("Отправить")) {
                                if (finalMo != null) resumeAfterDialog(finalMo, id, true);
                                else resumeAfterDialog(id, true);
                            }
                        }

                        @Override
                        public void onDismissedWithoutChoice() {
                            if (finalMo != null) resumeAfterDialog(finalMo, id, false);
                            else resumeAfterDialog(id, false);
                        }
                    });
                } catch (Throwable t) {
                    log("showPauseDialogPausedJava: " + t);
                }
            }
        });
    }

    private interface ActionDialogCallback {
        void onChoice(String choice);
        void onDismissedWithoutChoice();
    }

    // ============================================================
    // Material Design 3 (M3 / Material You) Semantic Color Tokens
    // Supports Android 12+ Dynamic Color with tonal M3 fallback
    // ============================================================

    private static boolean isDarkTheme(Context ctx) {
        if (!isDarkMethodChecked) {
            isDarkMethodChecked = true;
            try {
                Class<?> theme = Class.forName("org.telegram.ui.ActionBar.Theme");
                cachedIsDarkMethod = theme.getMethod("isCurrentThemeDark");
            } catch (Throwable ignored) {}
        }
        try {
            if (cachedIsDarkMethod != null) {
                Object r = cachedIsDarkMethod.invoke(null);
                if (r instanceof Boolean) return ((Boolean) r).booleanValue();
            }
        } catch (Throwable ignored) {}
        if (ctx != null) {
            try {
                int mask = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
                return mask == Configuration.UI_MODE_NIGHT_YES;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    public static class M3Palette {
        public final boolean dark;
        public final int surface;
        public final int surfaceContainerLow;
        public final int surfaceContainer;
        public final int surfaceContainerHigh;
        public final int surfaceContainerHighest;

        public final int primary;
        public final int onPrimary;
        public final int primaryContainer;
        public final int onPrimaryContainer;

        public final int secondaryContainer;
        public final int onSecondaryContainer;

        public final int error;
        public final int onError;
        public final int errorContainer;
        public final int onErrorContainer;

        public final int onSurface;
        public final int onSurfaceVariant;
        public final int outline;
        public final int outlineVariant;

        private static int getSysColor(Context ctx, String name, int fallback) {
            if (ctx != null && Build.VERSION.SDK_INT >= 31) {
                try {
                    int id = ctx.getResources().getIdentifier(name, "color", "android");
                    if (id != 0) {
                        return ctx.getColor(id);
                    }
                } catch (Throwable ignored) {}
            }
            return fallback;
        }

        private static int blend(int color1, int color2, float ratio) {
            float inv = 1.0f - ratio;
            int r = (int) (Color.red(color1) * inv + Color.red(color2) * ratio);
            int g = (int) (Color.green(color1) * inv + Color.green(color2) * ratio);
            int b = (int) (Color.blue(color1) * inv + Color.blue(color2) * ratio);
            return Color.rgb(Math.min(255, Math.max(0, r)), Math.min(255, Math.max(0, g)), Math.min(255, Math.max(0, b)));
        }

        public static M3Palette resolve(Context ctx) {
            return new M3Palette(ctx, isDarkTheme(ctx));
        }

        private M3Palette(Context ctx, boolean isDark) {
            this.dark = isDark;
            if (isDark) {
                int n900 = getSysColor(ctx, "system_neutral1_900", 0xFF191C20);
                int n800 = getSysColor(ctx, "system_neutral1_800", 0xFF2E3135);
                int n1000 = getSysColor(ctx, "system_neutral1_1000", 0xFF0C0E12);
                int n100 = getSysColor(ctx, "system_neutral1_100", 0xFFE2E2E9);
                int nv200 = getSysColor(ctx, "system_neutral2_200", 0xFFC4C6D0);
                int nv400 = getSysColor(ctx, "system_neutral2_400", 0xFF8E9099);
                int nv700 = getSysColor(ctx, "system_neutral2_700", 0xFF44474F);

                this.surface = blend(n900, n1000, 0.55f);
                this.surfaceContainerLow = blend(n900, n1000, 0.25f);
                this.surfaceContainer = n900;
                this.surfaceContainerHigh = blend(n900, n800, 0.45f);
                this.surfaceContainerHighest = blend(n900, n800, 0.85f);

                this.primary = getSysColor(ctx, "system_accent1_200", 0xFFB0C6FF);
                this.onPrimary = getSysColor(ctx, "system_accent1_800", 0xFF002D6E);
                this.primaryContainer = getSysColor(ctx, "system_accent1_700", 0xFF28437F);
                this.onPrimaryContainer = getSysColor(ctx, "system_accent1_100", 0xFFD9E2FF);

                this.secondaryContainer = getSysColor(ctx, "system_accent2_700", 0xFF3E4759);
                this.onSecondaryContainer = getSysColor(ctx, "system_accent2_100", 0xFFDAE2F9);

                this.error = 0xFFFFB4AB;
                this.onError = 0xFF690005;
                this.errorContainer = 0xFF5C1E22;
                this.onErrorContainer = 0xFFFFDAD6;

                this.onSurface = n100;
                this.onSurfaceVariant = nv200;
                this.outline = nv400;
                this.outlineVariant = nv700;
            } else {
                int n10 = getSysColor(ctx, "system_neutral1_10", 0xFFFBFBFF);
                int n50 = getSysColor(ctx, "system_neutral1_50", 0xFFF0F1F8);
                int n100 = getSysColor(ctx, "system_neutral1_100", 0xFFE3E5EE);
                int n900 = getSysColor(ctx, "system_neutral1_900", 0xFF1A1B20);
                int nv700 = getSysColor(ctx, "system_neutral2_700", 0xFF45464F);
                int nv500 = getSysColor(ctx, "system_neutral2_500", 0xFF757780);
                int nv200 = getSysColor(ctx, "system_neutral2_200", 0xFFC5C6D0);

                this.surface = blend(n10, n50, 0.25f);
                this.surfaceContainerLow = blend(n10, n50, 0.55f);
                this.surfaceContainer = n50;
                this.surfaceContainerHigh = blend(n50, n100, 0.50f);
                this.surfaceContainerHighest = n100;

                this.primary = getSysColor(ctx, "system_accent1_600", 0xFF3E5AA9);
                this.onPrimary = 0xFFFDFDFF;
                this.primaryContainer = getSysColor(ctx, "system_accent1_100", 0xFFD9E2FF);
                this.onPrimaryContainer = getSysColor(ctx, "system_accent1_900", 0xFF001945);

                this.secondaryContainer = getSysColor(ctx, "system_accent2_100", 0xFFDAE2F9);
                this.onSecondaryContainer = getSysColor(ctx, "system_accent2_900", 0xFF131C2B);

                this.error = 0xFFBA1A1A;
                this.onError = 0xFFFDFDFF;
                this.errorContainer = 0xFFFFDAD6;
                this.onErrorContainer = 0xFF410002;

                this.onSurface = n900;
                this.onSurfaceVariant = nv700;
                this.outline = nv500;
                this.outlineVariant = nv200;
            }
        }
    }

    private static int dpInt(float v) {
        return Math.round(dp(v));
    }

    public static Drawable createM3Ripple(int bgColor, int rippleColor, float topRadiusDp, float bottomRadiusDp, int strokeColor) {
        float tR = dp(topRadiusDp);
        float bR = dp(bottomRadiusDp);
        float[] radii = new float[] { tR, tR, tR, tR, bR, bR, bR, bR };

        GradientDrawable content = new GradientDrawable();
        content.setColor(bgColor);
        content.setCornerRadii(radii);
        if (strokeColor != 0) {
            content.setStroke(Math.max(1, dpInt(1f)), strokeColor);
        }

        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadii(radii);

        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static GradientDrawable createM3Shape(int bgColor, float topRadiusDp, float bottomRadiusDp, int strokeColor) {
        float tR = dp(topRadiusDp);
        float bR = dp(bottomRadiusDp);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadii(new float[] { tR, tR, tR, tR, bR, bR, bR, bR });
        if (strokeColor != 0) {
            gd.setStroke(Math.max(1, dpInt(1f)), strokeColor);
        }
        return gd;
    }

    private static final int ICON_PAUSE = 1;
    private static final int ICON_PLAY = 2;
    private static final int ICON_SEND = 3;
    private static final int ICON_SAVE = 4;
    private static final int ICON_CANCEL = 5;
    private static final int ICON_WAVEFORM = 6;
    private static final int ICON_ROUND_VIDEO = 7;

    private static class M3IconView extends View {
        private final int iconType;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        M3IconView(Context context, int iconType, int color) {
            super(context);
            this.iconType = iconType;
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(color);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setColor(color);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float s = Math.min(w, h);
            float cx = w * 0.5f;
            float cy = h * 0.5f;

            if (iconType == ICON_PAUSE) {
                float barW = s * 0.20f;
                float barH = s * 0.64f;
                float gap = s * 0.14f;
                float r = barW * 0.45f;
                rect.set(cx - gap * 0.5f - barW, cy - barH * 0.5f, cx - gap * 0.5f, cy + barH * 0.5f);
                canvas.drawRoundRect(rect, r, r, fillPaint);
                rect.set(cx + gap * 0.5f, cy - barH * 0.5f, cx + gap * 0.5f + barW, cy + barH * 0.5f);
                canvas.drawRoundRect(rect, r, r, fillPaint);
            } else if (iconType == ICON_PLAY) {
                float side = s * 0.64f;
                float triH = (float) (side * Math.sqrt(3.0) / 2.0);
                float left = cx - triH / 3.0f + s * 0.03f;
                float right = left + triH;
                path.rewind();
                path.moveTo(left, cy - side * 0.5f);
                path.lineTo(right, cy);
                path.lineTo(left, cy + side * 0.5f);
                path.close();
                fillPaint.setPathEffect(new android.graphics.CornerPathEffect(s * 0.09f));
                canvas.drawPath(path, fillPaint);
                fillPaint.setPathEffect(null);
            } else if (iconType == ICON_SEND) {
                float pad = s * 0.16f;
                path.rewind();
                path.moveTo(pad, pad + s * 0.04f);
                path.lineTo(w - pad, cy);
                path.lineTo(pad, h - pad - s * 0.04f);
                path.lineTo(pad + s * 0.16f, cy);
                path.close();
                fillPaint.setPathEffect(new android.graphics.CornerPathEffect(s * 0.07f));
                canvas.drawPath(path, fillPaint);
                fillPaint.setPathEffect(null);
            } else if (iconType == ICON_SAVE) {
                strokePaint.setStrokeWidth(Math.max(dp(1.8f), s * 0.105f));
                float top = cy - s * 0.30f;
                float midY = cy + s * 0.14f;
                float arrowW = s * 0.20f;
                canvas.drawLine(cx, top, cx, midY, strokePaint);
                path.rewind();
                path.moveTo(cx - arrowW, midY - arrowW * 0.85f);
                path.lineTo(cx, midY);
                path.lineTo(cx + arrowW, midY - arrowW * 0.85f);
                canvas.drawPath(path, strokePaint);
                float trayY = cy + s * 0.31f;
                canvas.drawLine(cx - s * 0.27f, trayY, cx + s * 0.27f, trayY, strokePaint);
            } else if (iconType == ICON_CANCEL) {
                strokePaint.setStrokeWidth(Math.max(dp(1.9f), s * 0.11f));
                float d = s * 0.24f;
                canvas.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint);
                canvas.drawLine(cx + d, cy - d, cx - d, cy + d, strokePaint);
            } else if (iconType == ICON_ROUND_VIDEO) {
                strokePaint.setStrokeWidth(Math.max(dp(1.8f), s * 0.095f));
                canvas.drawCircle(cx, cy, s * 0.36f, strokePaint);
                float side = s * 0.32f;
                float triH = (float) (side * Math.sqrt(3.0) / 2.0);
                float left = cx - triH / 3.0f + s * 0.02f;
                path.rewind();
                path.moveTo(left, cy - side * 0.5f);
                path.lineTo(left + triH, cy);
                path.lineTo(left, cy + side * 0.5f);
                path.close();
                fillPaint.setPathEffect(new android.graphics.CornerPathEffect(s * 0.05f));
                canvas.drawPath(path, fillPaint);
                fillPaint.setPathEffect(null);
            } else {
                // ICON_WAVEFORM (voice message / audio bars)
                float[] heights = new float[]{0.30f, 0.62f, 0.44f, 0.72f, 0.34f};
                float barW = s * 0.10f;
                float step = s * 0.165f;
                float startX = cx - step * 2.0f;
                float r = barW * 0.5f;
                for (int i = 0; i < heights.length; i++) {
                    float bh = s * heights[i];
                    float bx = startX + i * step;
                    rect.set(bx - barW * 0.5f, cy - bh * 0.5f, bx + barW * 0.5f, cy + bh * 0.5f);
                    canvas.drawRoundRect(rect, r, r, fillPaint);
                }
            }
        }
    }

    private static void showCustomActionDialog(final android.app.Activity activity,
                                                 final String title,
                                                 final String[] items,
                                                 final ActionDialogCallback callback) {
        try {
            final boolean[] choiceMade = {false};
            final M3Palette pal = M3Palette.resolve(activity);
            final boolean isPausedState = title != null && title.contains("(на паузе)");
            final String cleanTitle = isPausedState
                    ? title.replace(" (на паузе)", "").trim()
                    : (title != null ? title : "Сообщение");

            final Dialog dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCancelable(true);
            dialog.setCanceledOnTouchOutside(true);

            final LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(createM3Shape(pal.surfaceContainerHigh, 28f, 28f, 0));
            card.setPadding(dpInt(22f), dpInt(22f), dpInt(22f), dpInt(20f));
            if (Build.VERSION.SDK_INT >= 21) {
                card.setElevation(0f);
                card.setStateListAnimator(null);
            }

            // Header row: tonal icon badge + title & status
            LinearLayout headerRow = new LinearLayout(activity);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);

            int headerIconType;
            if (isPausedState) {
                headerIconType = ICON_PAUSE;
            } else if (cleanTitle.contains("Видео")) {
                headerIconType = ICON_ROUND_VIDEO;
            } else {
                headerIconType = ICON_WAVEFORM;
            }

            LinearLayout badge = new LinearLayout(activity);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(createM3Shape(pal.primaryContainer, 999f, 999f, 0));
            M3IconView headerIcon = new M3IconView(activity, headerIconType, pal.onPrimaryContainer);
            badge.addView(headerIcon, new LinearLayout.LayoutParams(dpInt(22f), dpInt(22f)));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dpInt(44f), dpInt(44f));
            badgeLp.rightMargin = dpInt(14f);
            headerRow.addView(badge, badgeLp);

            LinearLayout titleCol = new LinearLayout(activity);
            titleCol.setOrientation(LinearLayout.VERTICAL);

            TextView titleTv = new TextView(activity);
            titleTv.setText(cleanTitle);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f);
            titleTv.setTypeface(Typeface.DEFAULT_BOLD);
            titleTv.setTextColor(pal.onSurface);
            titleTv.setMaxLines(2);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            titleCol.addView(titleTv);

            if (isPausedState) {
                TextView statusPill = new TextView(activity);
                statusPill.setText("Отправка на паузе");
                statusPill.setAllCaps(false);
                statusPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
                statusPill.setTypeface(Typeface.DEFAULT_BOLD);
                statusPill.setTextColor(pal.onPrimaryContainer);
                statusPill.setBackground(createM3Shape(pal.primaryContainer, 999f, 999f, 0));
                statusPill.setPadding(dpInt(10f), dpInt(3f), dpInt(10f), dpInt(3f));
                LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                pillLp.topMargin = dpInt(5f);
                titleCol.addView(statusPill, pillLp);
            } else {
                TextView subTv = new TextView(activity);
                subTv.setText("Выберите действие");
                subTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
                subTv.setTextColor(pal.onSurfaceVariant);
                LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                subLp.topMargin = dpInt(2f);
                titleCol.addView(subTv, subLp);
            }

            headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
            LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            headerLp.bottomMargin = dpInt(18f);
            card.addView(headerRow, headerLp);

            // Order actions in M3 priority hierarchy while preserving exact choice strings
            final List<String> orderedItems = new ArrayList<String>();
            final String[] priorityOrder = new String[]{"Пауза", "Продолжить", "Отправить", "Сохранить", "Отменить"};
            for (String p : priorityOrder) {
                for (String it : items) {
                    if (p.equals(it) && !orderedItems.contains(it)) {
                        orderedItems.add(it);
                    }
                }
            }
            for (String it : items) {
                if (it != null && !orderedItems.contains(it)) {
                    orderedItems.add(it);
                }
            }

            for (int i = 0; i < orderedItems.size(); i++) {
                final String choice = orderedItems.get(i);
                final int bgColor;
                final int fgColor;
                final int subColor;
                final int iconType;
                final String subtitle;
                final boolean isDestructive = "Отменить".equals(choice);

                if ("Пауза".equals(choice)) {
                    bgColor = pal.primary;
                    fgColor = pal.onPrimary;
                    subColor = (pal.onPrimary & 0x00FFFFFF) | 0xCC000000;
                    iconType = ICON_PAUSE;
                    subtitle = "Приостановить отправку";
                } else if ("Продолжить".equals(choice)) {
                    bgColor = pal.primary;
                    fgColor = pal.onPrimary;
                    subColor = (pal.onPrimary & 0x00FFFFFF) | 0xCC000000;
                    iconType = ICON_PLAY;
                    subtitle = "Возобновить отправку";
                } else if ("Отправить".equals(choice)) {
                    bgColor = pal.primaryContainer;
                    fgColor = pal.onPrimaryContainer;
                    subColor = (pal.onPrimaryContainer & 0x00FFFFFF) | 0xB8000000;
                    iconType = ICON_SEND;
                    subtitle = "Отправить сейчас";
                } else if ("Сохранить".equals(choice)) {
                    bgColor = pal.secondaryContainer;
                    fgColor = pal.onSecondaryContainer;
                    subColor = (pal.onSecondaryContainer & 0x00FFFFFF) | 0xB8000000;
                    iconType = ICON_SAVE;
                    subtitle = "Копировать в Загрузки";
                } else if (isDestructive) {
                    bgColor = pal.errorContainer;
                    fgColor = pal.onErrorContainer;
                    subColor = (pal.onErrorContainer & 0x00FFFFFF) | 0xB8000000;
                    iconType = ICON_CANCEL;
                    subtitle = "Удалить сообщение";
                } else {
                    bgColor = pal.surfaceContainerHighest;
                    fgColor = pal.onSurface;
                    subColor = pal.onSurfaceVariant;
                    iconType = ICON_WAVEFORM;
                    subtitle = null;
                }

                int rippleColor = (fgColor & 0x00FFFFFF) | 0x26000000;

                LinearLayout pillBtn = new LinearLayout(activity);
                pillBtn.setOrientation(LinearLayout.HORIZONTAL);
                pillBtn.setGravity(Gravity.CENTER_VERTICAL);
                pillBtn.setMinimumHeight(dpInt(54f));
                pillBtn.setPadding(dpInt(18f), dpInt(10f), dpInt(18f), dpInt(10f));
                pillBtn.setBackground(createM3Ripple(bgColor, rippleColor, 999f, 999f, 0));
                pillBtn.setClickable(true);
                pillBtn.setFocusable(true);
                if (Build.VERSION.SDK_INT >= 21) {
                    pillBtn.setElevation(0f);
                    pillBtn.setStateListAnimator(null);
                }

                M3IconView btnIcon = new M3IconView(activity, iconType, fgColor);
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dpInt(20f), dpInt(20f));
                iconLp.rightMargin = dpInt(14f);
                pillBtn.addView(btnIcon, iconLp);

                LinearLayout labelCol = new LinearLayout(activity);
                labelCol.setOrientation(LinearLayout.VERTICAL);

                TextView labelTv = new TextView(activity);
                labelTv.setText(choice);
                labelTv.setAllCaps(false);
                labelTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
                labelTv.setTypeface(Typeface.DEFAULT_BOLD);
                labelTv.setTextColor(fgColor);
                labelTv.setMaxLines(1);
                labelTv.setEllipsize(TextUtils.TruncateAt.END);
                labelCol.addView(labelTv);

                if (subtitle != null) {
                    TextView subLabelTv = new TextView(activity);
                    subLabelTv.setText(subtitle);
                    subLabelTv.setAllCaps(false);
                    subLabelTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
                    subLabelTv.setTextColor(subColor);
                    subLabelTv.setMaxLines(1);
                    subLabelTv.setEllipsize(TextUtils.TruncateAt.END);
                    labelCol.addView(subLabelTv);
                }

                pillBtn.addView(labelCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

                pillBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        choiceMade[0] = true;
                        try { dialog.dismiss(); } catch (Throwable ignored) {}
                        try { callback.onChoice(choice); } catch (Throwable t) { log("onChoice: " + t); }
                    }
                });

                LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (isDestructive && i > 0) {
                    btnLp.topMargin = dpInt(10f);
                } else if (i > 0) {
                    btnLp.topMargin = dpInt(8f);
                }
                card.addView(pillBtn, btnLp);
            }

            dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(android.content.DialogInterface d) {
                    if (!choiceMade[0]) {
                        try { callback.onDismissedWithoutChoice(); } catch (Throwable t) {
                            log("onDismissedWithoutChoice: " + t);
                        }
                    }
                }
            });

            dialog.setContentView(card);
            Window win = dialog.getWindow();
            if (win != null) {
                win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                win.setDimAmount(0.42f);
                int screenW = activity.getResources().getDisplayMetrics().widthPixels;
                int targetW = Math.min(screenW - dpInt(48f), dpInt(360f));
                win.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT);
                win.setGravity(Gravity.CENTER);
            }

            card.setAlpha(0f);
            card.setScaleX(0.94f);
            card.setScaleY(0.94f);
            dialog.show();
            card.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(160L)
                    .setInterpolator(new DecelerateInterpolator(1.8f))
                    .start();
        } catch (Throwable t) {
            log("showCustomActionDialog: " + t);
            if (callback != null) {
                try { callback.onDismissedWithoutChoice(); } catch (Throwable t2) {}
            }
        }
    }

    public static void load() {
        if (loaded) return;
        loaded = true;
        try {
            enabled = true;
            moClass = Class.forName("org.telegram.messenger.MessageObject");
            loadPrefs();
            loadPaused();
            setupHooks();
            log("load: hooks installed");
        } catch (Throwable t) {
            log("load error: " + t);
        }
    }

    public static void unload() {
        if (!loaded) return;
        loaded = false;
        if (mainHandler != null) {
            try { mainHandler.removeCallbacksAndMessages(null); } catch (Throwable t) {}
        }
        for (XC_MethodHook.Unhook h : hooks) {
            try { h.unhook(); } catch (Throwable t) {}
        }
        hooks.clear();
        pausedIds.clear();
        delayDeadlines.clear();
        skipDelayIds.clear();
        synchronized (deferred) { deferred.clear(); }
        synchronized (savedIds) { savedIds.clear(); }
        synchronized (chatActivityMap) { chatActivityMap.clear(); }
        bypassCancelIds.clear();
    }

    public static void setEnabled(boolean on) {
        enabled = on;
    }

    public static boolean isPaused(long id) {
        return pausedIds.contains(id);
    }

    // ============================================================
    // prefs: send delay (sec) and save-canceled-to-Downloads
    // ============================================================

    private static volatile int delayPref = 0;
    private static volatile boolean savePref = false;
    private static final Object deferredLock = new Object();
    private static final Map<Long, DelayJob> deferred = new HashMap<Long, DelayJob>();
    private static final Map<Long, long[]> delayDeadlines = new ConcurrentHashMap<Long, long[]>(); // id -> [deadlineMs, totalMs]
    private static final Set<Long> skipDelayIds = Collections.newSetFromMap(new ConcurrentHashMap<Long, Boolean>());
    private static final Set<Long> savedIds = new HashSet<Long>();
    private static final Map<String, Long> recentFire = new HashMap<String, Long>();
    private static Handler mainHandler;
    // Per-id bypass instead of a single global flag: a global boolean caused a race
    // where a standardCancel() on one message could momentarily suppress the cancel
    // hook for a totally different message being canceled at the same time.
    private static final Set<Long> bypassCancelIds = java.util.Collections.synchronizedSet(new HashSet<Long>());
    private static final Map<Integer, android.app.Activity> chatActivityMap = new HashMap<Integer, android.app.Activity>();

    private static class DelayJob {
        Object self;
        Object[] args;
        int acc;
        long id;
        int kind;
        DelayJob(Object s, Object[] a, int account, long mid, int k) {
            self = s; args = a; acc = account; id = mid; kind = k;
        }
    }

    public static void setPrefs(long delaySeconds, boolean saveCanceled) {
        delayPref = delaySeconds > 0 ? (int) Math.min(delaySeconds, 120L) : 0;
        savePref = saveCanceled;
        persistPrefs();
        log("setPrefs: delay=" + delayPref + " save=" + savePref);
    }

    private static void persistPrefs() {
        try {
            android.content.SharedPreferences p = prefs();
            if (p == null) return;
            p.edit().putInt("delay", delayPref).putBoolean("save", savePref).apply();
        } catch (Throwable t) {}
    }

    private static void loadPrefs() {
        try {
            android.content.SharedPreferences p = prefs();
            if (p == null) return;
            delayPref = p.getInt("delay", 0);
            savePref = p.getBoolean("save", false);
            log("loadPrefs: delay=" + delayPref + " save=" + savePref);
        } catch (Throwable t) {
            log("loadPrefs: " + t);
        }
    }

    private static android.content.SharedPreferences prefs() {
        try {
            Context ctx = appContext();
            if (ctx == null) return null;
            return ctx.getSharedPreferences("send_pause_prefs", 0);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void persistPaused() {
        try {
            android.content.SharedPreferences p = prefs();
            if (p == null) return;
            StringBuilder sb = new StringBuilder();
            synchronized (pausedIds) {
                for (long id : pausedIds) {
                    if (sb.length() > 0) sb.append(',');
                    sb.append(id);
                }
            }
            p.edit().putString("paused_ids", sb.toString()).commit();
        } catch (Throwable t) {}
    }

    private static void loadPaused() {
        try {
            android.content.SharedPreferences p = prefs();
            if (p == null) return;
            String raw = p.getString("paused_ids", "");
            if (raw == null || raw.isEmpty()) return;
            int n = 0;
            synchronized (pausedIds) {
                for (String part : raw.split(",")) {
                    try {
                        pausedIds.add(Long.parseLong(part.trim()));
                        n++;
                    } catch (Throwable t) {}
                }
            }
            log("loadPaused: restored " + n);
        } catch (Throwable t) {
            log("loadPaused: " + t);
        }
    }

    private static void hookRetryBlock() {
        try {
            Class<?> cls = Class.forName("org.telegram.messenger.SendMessagesHelper");
            int hooked = 0;
            for (Method m : cls.getDeclaredMethods()) {
                if (!m.getName().equals("retrySendMessage")) continue;
                if (m.getParameterTypes().length == 0) continue;
                if (!m.getParameterTypes()[0].isAssignableFrom(moClass)) continue;
                XC_MethodHook.Unhook h = XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    public void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (pausedIds.isEmpty() || !enabled) return;
                            Object mo = param.args[0];
                            long id = msgId(mo);
                            if (id != 0 && pausedIds.contains(id)) {
                                param.setResult(Boolean.FALSE);
                                log("retryBlock: paused id=" + id + " -> skip auto-resend");
                            }
                        } catch (Throwable t) {}
                    }
                });
                if (h != null) { hooks.add(h); hooked++; }
            }
            log("hookRetryBlock: hooked " + hooked);
        } catch (Throwable t) {
            log("hookRetryBlock: " + t);
        }
    }

    private static void hookSendBlock() {
        try {
            Class<?> cls = Class.forName("org.telegram.messenger.SendMessagesHelper");
            Class<?> paramsClass = null;
            try {
                paramsClass = Class.forName("org.telegram.messenger.SendMessagesHelper$SendMessageParams");
            } catch (Throwable ignored) {}
            final Class<?> fParamsClass = paramsClass;
            int hooked = 0;
            for (Method m : cls.getDeclaredMethods()) {
                if (!m.getName().equals("sendMessage")) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 0) continue;
                final Class<?> p0 = pt[0];
                final boolean isMo = moClass != null && p0.isAssignableFrom(moClass);
                final boolean isParams = fParamsClass != null && p0 == fParamsClass;
                final boolean isList = ArrayList.class.isAssignableFrom(p0);
                if (!isMo && !isParams && !isList) continue;
                final Class<?> retType = m.getReturnType();
                XC_MethodHook.Unhook h = XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    public void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (pausedIds.isEmpty() || !enabled) return;
                            Object arg0 = param.args[0];
                            if (arg0 == null) return;
                            if (isMo) {
                                long id = msgId(arg0);
                                if (id != 0 && pausedIds.contains(id)) {
                                    param.setResult(retType == boolean.class ? Boolean.FALSE : (retType == int.class ? Integer.valueOf(0) : null));
                                    log("sendBlock(MO): paused id=" + id + " -> skip auto-send");
                                }
                            } else if (isParams) {
                                Object rmo = gf(arg0, "retryMessageObject");
                                if (rmo != null) {
                                    long id = msgId(rmo);
                                    if (id != 0 && pausedIds.contains(id)) {
                                        param.setResult(null);
                                        log("sendBlock(Params): paused id=" + id + " -> skip auto-send");
                                    }
                                }
                            } else if (isList && arg0 instanceof ArrayList) {
                                ArrayList<?> list = (ArrayList<?>) arg0;
                                boolean removed = false;
                                for (int i = list.size() - 1; i >= 0; i--) {
                                    long id = msgId(list.get(i));
                                    if (id != 0 && pausedIds.contains(id)) {
                                        list.remove(i);
                                        removed = true;
                                        log("sendBlock(List): paused id=" + id + " -> removed");
                                    }
                                }
                                if (removed && list.isEmpty()) {
                                    param.setResult(retType == int.class ? Integer.valueOf(0) : (retType == boolean.class ? Boolean.FALSE : null));
                                }
                            }
                        } catch (Throwable t) {}
                    }
                });
                if (h != null) { hooks.add(h); hooked++; }
            }
            log("hookSendBlock: hooked " + hooked);
        } catch (Throwable t) {
            log("hookSendBlock: " + t);
        }
    }

    private static void hookUnsentBlock() {
        try {
            Class<?> cls = Class.forName("org.telegram.messenger.SendMessagesHelper");
            int hooked = 0;
            for (Method m : cls.getDeclaredMethods()) {
                final String mn = m.getName();
                if (!mn.equals("sendMessagesInternal") && !mn.equals("didGetUnsentMessages") && !mn.equals("processUnsentMessages")) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 0) continue;
                if (!ArrayList.class.isAssignableFrom(pt[0])) continue;
                final boolean checkSecondList = mn.equals("processUnsentMessages") && pt.length > 1 && ArrayList.class.isAssignableFrom(pt[1]);
                XC_MethodHook.Unhook h = XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    public void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (pausedIds.isEmpty() || !enabled) return;
                            boolean removedAny = false;
                            boolean allEmpty = true;
                            int maxIdx = checkSecondList ? 2 : 1;
                            for (int a = 0; a < maxIdx && a < param.args.length; a++) {
                                Object listObj = param.args[a];
                                if (!(listObj instanceof ArrayList)) continue;
                                ArrayList<?> list = (ArrayList<?>) listObj;
                                for (int i = list.size() - 1; i >= 0; i--) {
                                    Object mo = list.get(i);
                                    long id = msgId(mo);
                                    if (id != 0 && pausedIds.contains(id)) {
                                        list.remove(i);
                                        removedAny = true;
                                        log("unsentBlock(" + mn + "): id=" + id + " removed from list");
                                    }
                                }
                                if (!list.isEmpty()) {
                                    allEmpty = false;
                                }
                            }
                            if (removedAny && allEmpty) {
                                param.setResult(null);
                                log("unsentBlock(" + mn + "): list emptied -> skip");
                            }
                        } catch (Throwable t) {}
                    }
                });
                if (h != null) { hooks.add(h); hooked++; log("hookUnsentBlock: hooked " + mn); }
            }
            log("hookUnsentBlock: total " + hooked);
        } catch (Throwable t) {
            log("hookUnsentBlock: " + t);
        }
    }

    private static void hookChatActivityTracking() {
        try {
            Class<?> chatActivityClass = Class.forName("org.telegram.ui.ChatActivity");
            Method onResume = findDeclared(chatActivityClass, "onResume", new Class<?>[0]);
            if (onResume != null) {
                XC_MethodHook.Unhook h = XposedBridge.hookMethod(onResume, new XC_MethodHook() {
                    @Override
                    public void beforeHookedMethod(MethodHookParam param) {
                        try {
                            Object fragment = param.thisObject;
                            if (fragment == null) return;
                            int acc = 0;
                            Method getAccount = findMethod(fragment.getClass(), "getCurrentAccount", new Class<?>[0]);
                            if (getAccount != null) {
                                Object accObj = getAccount.invoke(fragment);
                                if (accObj instanceof Integer) acc = (Integer) accObj;
                            }
                            Method getParent = findMethod(fragment.getClass(), "getParentActivity", new Class<?>[0]);
                            android.app.Activity act = null;
                            if (getParent != null) {
                                Object a = getParent.invoke(fragment);
                                if (a instanceof android.app.Activity) act = (android.app.Activity) a;
                            }
                            if (act == null) {
                                act = findTopChatActivity(acc);
                            }
                            if (act != null) {
                                synchronized (chatActivityMap) {
                                    chatActivityMap.put(acc, act);
                                }
                            }
                            log("ChatActivity onResume: acc=" + acc + " act=" + act);
                        } catch (Throwable t) {}
                    }
                });
                if (h != null) hooks.add(h);
            }
            Method onPause = findDeclared(chatActivityClass, "onPause", new Class<?>[0]);
            if (onPause != null) {
                XC_MethodHook.Unhook h = XposedBridge.hookMethod(onPause, new XC_MethodHook() {
                    @Override
                    public void beforeHookedMethod(MethodHookParam param) {
                        try {
                            Object fragment = param.thisObject;
                            if (fragment == null) return;
                            int acc = 0;
                            Method getAccount = findMethod(fragment.getClass(), "getCurrentAccount", new Class<?>[0]);
                            if (getAccount != null) {
                                Object accObj = getAccount.invoke(fragment);
                                if (accObj instanceof Integer) acc = (Integer) accObj;
                            }
                            synchronized (chatActivityMap) {
                                chatActivityMap.remove(acc);
                            }
                        } catch (Throwable t) {}
                    }
                });
                if (h != null) hooks.add(h);
            }
            log("hookChatActivityTracking: installed");
        } catch (Throwable t) {
            log("hookChatActivityTracking: " + t);
        }
    }

    private static android.app.Activity findTopChatActivity(int account) {
        android.app.Activity act = getChatActivity(account);
        if (act != null && !act.isFinishing()) return act;
        try {
            Class<?> la = Class.forName("org.telegram.ui.LaunchActivity");
            Field f = la.getField("instance");
            Object inst = f.get(null);
            if (inst instanceof android.app.Activity && !((android.app.Activity) inst).isFinishing()) {
                synchronized (chatActivityMap) {
                    chatActivityMap.put(account, (android.app.Activity) inst);
                }
                return (android.app.Activity) inst;
            }
        } catch (Throwable t) {}
        return null;
    }

    private static android.app.Activity getChatActivity(int account) {
        synchronized (chatActivityMap) {
            return chatActivityMap.get(account);
        }
    }

    // ============================================================
    // diagnostics (read from Python settings UI)
    // ============================================================

    private static final StringBuilder diag = new StringBuilder();
    private static final int DIAG_MAX = 60;

    private static void diag(String s) {
        synchronized (diag) {
            diag.append(System.currentTimeMillis() % 100000L).append(" ").append(s).append('\n');
            while (diag.length() > 6000) diag.delete(0, diag.indexOf("\n") + 1);
        }
    }

    public static String status() {
        synchronized (diag) {
            return diag.toString();
        }
    }

    public static int hookCount() {
        synchronized (hooks) { return hooks.size(); }
    }

    // ============================================================
    // hooks
    // ============================================================

    private static void setupHooks() {
        hookCancel();
        hookCellTap();
        hookCellDraw();
        hookDeleteMessages();
        hookNotificationCenter();
        hookUploadStart();
        hookRetryBlock();
        hookSendBlock();
        hookUnsentBlock();
        hookChatActivityTracking();
    }

    private static void hookCancel() {
        try {
            Class<?> cls = Class.forName("org.telegram.messenger.SendMessagesHelper");
            Method m1 = findDeclared(cls, "cancelSendingMessage", new Class<?>[]{moClass});
            Method m2 = findDeclared(cls, "cancelSendingMessage", new Class<?>[]{ArrayList.class});
            if (m1 == null && m2 == null) {
                log("hookCancel: no overloads found");
                return;
            }
            if (m1 != null) {
                try {
                    XC_MethodHook.Unhook h = XposedBridge.hookMethod(m1, new XC_MethodHook() {
                        @Override
                        public void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (!enabled) return;
                                Object mo = param.args[0];
                                if (mo == null) return;
                                log("cancelHook(MO) body");
                                handleCancel(mo, param);
                            } catch (Throwable t) {
                                log("cancelHook(MO): " + t);
                            }
                        }
                    });
                    if (h != null) { hooks.add(h); log("hookCancel: MessageObject overload hooked"); }
                } catch (Throwable t) {
                    log("hookCancel: MO attach: " + t);
                }
            }
            if (m2 != null) {
                try {
                    XC_MethodHook.Unhook h = XposedBridge.hookMethod(m2, new XC_MethodHook() {
                        @Override
                        public void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (!enabled) return;
                                Object l = param.args[0];
                                if (!(l instanceof ArrayList)) return;
                                ArrayList<?> list = (ArrayList<?>) l;
                                if (list.size() != 1) return;
                                log("cancelHook(AL) body size=" + list.size());
                                Object mo = list.get(0);
                                if (mo == null) return;
                                handleCancel(mo, param);
                            } catch (Throwable t) {
                                log("cancelHook(AL): " + t);
                            }
                        }
                    });
                    if (h != null) { hooks.add(h); log("hookCancel: ArrayList overload hooked"); }
                } catch (Throwable t) {
                    log("hookCancel: AL attach: " + t);
                }
            }
        } catch (Throwable t) {
            log("hookCancel: " + t);
        }
    }

    private static void handleCancel(Object mo, XC_MethodHook.MethodHookParam param) {
        long id = msgId(mo);
        if (id == 0) return;
        if (bypassCancelIds.contains(id)) {
            return; // allow original cancelSendingMessage for this specific id
        }
        if (!isPausable(mo)) {
            log("cancel skip (not pausable) id=" + id);
            return;
        }
        log("cancel fired id=" + id + " voice=" + boolOf(mo, "isVoice")
                + " round=" + boolOf(mo, "isRoundVideo")
                + " out=" + boolOf(mo, "isOut"));

        // Always prevent host's original immediate deletion of the message
        param.setResult(null);

        boolean alreadyPaused;
        synchronized (pausedIds) {
            alreadyPaused = pausedIds.contains(id);
        }
        boolean inDelay;
        synchronized (deferred) {
            inDelay = deferred.containsKey(id);
        }
        if (inDelay) {
            log("cancel during delay -> immediate pause id=" + id);
            setPause(mo, id);
            return;
        }
        if (alreadyPaused) {
            log("cancel on paused id=" + id);
            showPauseDialogPausedJava(mo, id, accountOf(mo));
            return;
        }
        // Normal sending: cancel active upload and pause immediately
        cancelUploadOnly(mo, id);
        setPause(mo, id);
    }

    private static void cancelUploadOnly(Object mo, long id) {
        try {
            int acc = accountOf(mo);
            Object smh = getSmh(acc);
            if (smh == null) return;
            Field f = findField(smh.getClass(), "delayedMessages");
            if (f == null) return;
            Object map = f.get(smh);
            if (!(map instanceof Map)) return;
            Map<?, ?> m = (Map<?, ?>) map;
            for (Object e0 : m.entrySet()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) e0;
                Object v = e.getValue();
                if (!(v instanceof ArrayList)) continue;
                ArrayList<?> list = (ArrayList<?>) v;
                for (int i = 0; i < list.size(); i++) {
                    Object cand = list.get(i);
                    Object obj = gf(cand, "obj");
                    if (obj == null || msgId(obj) != id) continue;
                    Object uploads = gf(cand, "uploads");
                    if (uploads instanceof Map) {
                        for (Object op : ((Map<?, ?>) uploads).values()) {
                            try {
                                Method cm = findMethod(op.getClass(), "cancel", new Class<?>[0]);
                                if (cm != null) cm.invoke(op);
                            } catch (Throwable t) {}
                        }
                    }
                    Object key = e.getKey();
                    if (key instanceof String) {
                        String loc = (String) key;
                        Object fl = callGetInstance("org.telegram.messenger.FileLoader", acc);
                        if (fl != null) {
                            Method cm = findMethod(fl.getClass(), "cancelFileUpload", new Class<?>[]{String.class, boolean.class});
                            if (cm != null) cm.invoke(fl, loc, Boolean.FALSE);
                        }
                    }
                    break;
                }
            }
        } catch (Throwable t) {
            log("cancelUploadOnly: " + t);
        }
    }

    private static void standardCancel(final Object mo, final long id, final boolean save) {
        boolean wasPaused = pausedIds.remove(id);
        if (wasPaused) persistPaused();
        delayDeadlines.remove(id);
        synchronized (deferred) { deferred.remove(id); }
        final Runnable doCancel = new Runnable() {
            @Override
            public void run() {
                finishStandardCancel(mo, id, save);
            }
        };
        if ((save || savePref) && mo != null) {
            saveToDownloads(mo, save, doCancel);
        } else {
            doCancel.run();
        }
    }

    private static void finishStandardCancel(Object mo, long id, boolean save) {
        try {
            bypassCancelIds.add(id);
            int acc = mo != null ? accountOf(mo) : 0;
            Object smh = getSmh(acc);
            boolean cancelled = false;
            if (smh != null && mo != null) {
                Method m = findMethod(smh.getClass(), "cancelSendingMessage", new Class<?>[]{moClass != null ? moClass : mo.getClass()});
                if (m != null) {
                    try {
                        m.invoke(smh, mo);
                        cancelled = true;
                    } catch (Throwable t) {
                        log("standardCancel invoke error: " + t);
                    }
                }
                if (!cancelled) {
                    Method mList = findMethod(smh.getClass(), "cancelSendingMessage", new Class<?>[]{ArrayList.class});
                    if (mList != null) {
                        ArrayList<Object> list = new ArrayList<Object>();
                        list.add(mo);
                        try {
                            mList.invoke(smh, list);
                            cancelled = true;
                        } catch (Throwable t) {}
                    }
                }
            }
            if (!cancelled) {
                Object mc = callGetInstance("org.telegram.messenger.MessagesController", acc);
                if (mc != null) {
                    ArrayList<Integer> ids = new ArrayList<Integer>();
                    ids.add(Integer.valueOf((int) id));
                    for (Method mDel : mc.getClass().getDeclaredMethods()) {
                        if ("deleteMessages".equals(mDel.getName())) {
                            Class<?>[] pt = mDel.getParameterTypes();
                            if (pt.length >= 1 && pt[0] == ArrayList.class) {
                                Object[] args = new Object[pt.length];
                                args[0] = ids;
                                try {
                                    mDel.invoke(mc, args);
                                    cancelled = true;
                                    log("standardCancel: deleted via MessagesController");
                                    break;
                                } catch (Throwable tDel) {}
                            }
                        }
                    }
                }
            }
            log("standardCancel done: id=" + id + " save=" + save + " cancelled=" + cancelled);
        } catch (Throwable t) {
            log("standardCancel: " + t);
        } finally {
            bypassCancelIds.remove(id);
        }
    }

    private static void standardCancel(long id, boolean save) {
        Object mo = findMo(id);
        standardCancel(mo, id, save);
    }

    private static void markPausedInStorage(Object mo) {
        if (mo == null) return;
        try {
            Object owner = gf(mo, "messageOwner");
            if (owner == null) return;
            int acc = accountOf(mo);
            Object storage = callGetInstance("org.telegram.messenger.MessagesStorage", acc);
            if (storage == null) return;
            boolean scheduled = boolField(owner, "scheduled") || boolField(mo, "scheduled");
            int mode = scheduled ? 1 : 0; // ChatActivity.MODE_SCHEDULED = 1
            Method m = findMethod(storage.getClass(), "markMessageAsSendError", new Class<?>[]{owner.getClass(), int.class});
            if (m == null) {
                for (Method cand : storage.getClass().getMethods()) {
                    if ("markMessageAsSendError".equals(cand.getName())) {
                        Class<?>[] pt = cand.getParameterTypes();
                        if (pt.length == 2 && pt[1] == int.class && pt[0].isAssignableFrom(owner.getClass())) {
                            m = cand;
                            break;
                        }
                    }
                }
            }
            if (m != null) {
                m.invoke(storage, owner, Integer.valueOf(mode));
                log("markPausedInStorage: send_state=2 id=" + msgId(mo) + " mode=" + mode);
            }
        } catch (Throwable t) {
            log("markPausedInStorage: " + t);
        }
    }

    private static void setPause(Object mo, long id) {
        delayDeadlines.remove(id);
        synchronized (pausedIds) {
            pausedIds.add(id);
        }
        persistPaused();
        markPausedInStorage(mo);
        postUpdate(mo);
        log("setPause: id=" + id);
    }

    private static void setPause(long id) {
        // Find mo by id
        int maxAcc = maxAccountCount();
        for (int a = 0; a < maxAcc; a++) {
            Object smh = getSmh(a);
            if (smh == null) continue;
            try {
                Field f = findField(smh.getClass(), "delayedMessages");
                if (f != null) {
                    Object map = f.get(smh);
                    if (map instanceof Map) {
                        for (Object e0 : ((Map<?, ?>) map).entrySet()) {
                            Object v = ((Map.Entry<?, ?>) e0).getValue();
                            if (!(v instanceof ArrayList)) continue;
                            for (Object cand : (ArrayList<?>) v) {
                                Object obj = gf(cand, "obj");
                                if (obj != null && msgId(obj) == id) {
                                    setPause(obj, id);
                                    return;
                                }
                            }
                        }
                    }
                }
                // Check sendingMessages
                Field fs = findField(smh.getClass(), "sendingMessages");
                if (fs != null) {
                    Object sm = fs.get(smh);
                    if (sm instanceof Map) {
                        for (Object e0 : ((Map<?, ?>) sm).entrySet()) {
                            Object msg = ((Map.Entry<?, ?>) e0).getValue();
                            if (msg != null && msgId(msg) == id) {
                                setPause(msg, id);
                                return;
                            }
                        }
                    } else if (sm instanceof android.util.SparseArray) {
                        android.util.SparseArray<?> sa = (android.util.SparseArray<?>) sm;
                        for (int i = 0; i < sa.size(); i++) {
                            Object msg = sa.valueAt(i);
                            if (msg != null && msgId(msg) == id) {
                                setPause(msg, id);
                                return;
                            }
                        }
                    }
                }
            } catch (Throwable t) {}
        }
        // Fallback: just add to pausedIds without postUpdate
        pausedIds.add(id);
        persistPaused();
        log("setPause: id=" + id + " (no mo)");
    }

    private static void resumeAfterDialog(Object mo, long id, boolean ignoreDelay) {
        // Always clear the paused flag first, or upload/send hooks will keep blocking it.
        boolean wasPaused;
        synchronized (pausedIds) {
            wasPaused = pausedIds.remove(id);
        }
        if (wasPaused) {
            persistPaused();
        }
        if (ignoreDelay) {
            skipDelayIds.add(id);
            delayDeadlines.remove(id);
        }
        boolean firedFromQueue = (!ignoreDelay && wasPaused) ? requeueDeferredIfQueued(id) : fireDeferredIfQueued(id);
        if (!firedFromQueue) {
            resume(mo);
        }
        if (wasPaused) {
            postUpdate(mo);
        }
        log("resumeAfterDialog: id=" + id + " ignoreDelay=" + ignoreDelay + " wasPaused=" + wasPaused
                + " firedFromQueue=" + firedFromQueue);
    }

    private static void resumeAfterDialog(long id, boolean ignoreDelay) {
        // Find mo by id
        int maxAcc = maxAccountCount();
        for (int a = 0; a < maxAcc; a++) {
            Object smh = getSmh(a);
            if (smh == null) continue;
            try {
                Field f = findField(smh.getClass(), "delayedMessages");
                if (f != null) {
                    Object map = f.get(smh);
                    if (map instanceof Map) {
                        for (Object e0 : ((Map<?, ?>) map).entrySet()) {
                            Object v = ((Map.Entry<?, ?>) e0).getValue();
                            if (!(v instanceof ArrayList)) continue;
                            for (Object cand : (ArrayList<?>) v) {
                                Object obj = gf(cand, "obj");
                                if (obj != null && msgId(obj) == id) {
                                    resumeAfterDialog(obj, id, ignoreDelay);
                                    return;
                                }
                            }
                        }
                    }
                }
                // Check sendingMessages
                Field fs = findField(smh.getClass(), "sendingMessages");
                if (fs != null) {
                    Object sm = fs.get(smh);
                    if (sm instanceof Map) {
                        for (Object e0 : ((Map<?, ?>) sm).entrySet()) {
                            Object msg = ((Map.Entry<?, ?>) e0).getValue();
                            if (msg != null && msgId(msg) == id) {
                                resumeAfterDialog(msg, id, ignoreDelay);
                                return;
                            }
                        }
                    } else if (sm instanceof android.util.SparseArray) {
                        android.util.SparseArray<?> sa = (android.util.SparseArray<?>) sm;
                        for (int i = 0; i < sa.size(); i++) {
                            Object msg = sa.valueAt(i);
                            if (msg != null && msgId(msg) == id) {
                                resumeAfterDialog(msg, id, ignoreDelay);
                                return;
                            }
                        }
                    }
                }
            } catch (Throwable t) {}
        }
        // Fallback: message not found in either queue. Still clear the paused flag
        // (otherwise it stays stuck forever) and try both resume paths.
        boolean wasPaused;
        synchronized (pausedIds) {
            wasPaused = pausedIds.remove(id);
        }
        if (wasPaused) {
            persistPaused();
        }
        if (ignoreDelay) {
            skipDelayIds.add(id);
            delayDeadlines.remove(id);
        }
        if (!ignoreDelay && wasPaused) {
            requeueDeferredIfQueued(id);
        } else {
            fireDeferredIfQueued(id);
        }
        log("resumeAfterDialog: id=" + id + " ignoreDelay=" + ignoreDelay + " wasPaused=" + wasPaused + " (no mo)");
    }
    // late pause: upload finished, network send already in progress
    // ============================================================

    private static boolean latePause(long id, Object mo) {
        try {
            Object smh = getSmh(accountOf(mo));
            if (smh == null) { log("latePause: no smh"); return false; }
            Object owner = gf(mo, "messageOwner");
            boolean scheduled = owner != null && boolField(owner, "scheduled");
            Field f = findField(smh.getClass(), "sendingMessages");
            if (f == null) { log("latePause: no sendingMessages field"); return false; }
            Object map = f.get(smh);
            Object sendingMsg = null;
            if (map instanceof Map) {
                sendingMsg = ((Map<?, ?>) map).get(Integer.valueOf((int) id));
                if (sendingMsg == null) {
                    for (Object e0 : ((Map<?, ?>) map).entrySet()) {
                        Map.Entry<?, ?> e = (Map.Entry<?, ?>) e0;
                        Object v = e.getValue();
                        if (v != null && msgId(v) == id) { sendingMsg = v; break; }
                    }
                }
            } else if (map instanceof android.util.SparseArray) {
                android.util.SparseArray<?> sa = (android.util.SparseArray<?>) map;
                sendingMsg = sa.get((int) id);
                if (sendingMsg == null) {
                    for (int i = 0; i < sa.size(); i++) {
                        Object v = sa.valueAt(i);
                        if (v != null && msgId(v) == id) { sendingMsg = v; break; }
                    }
                }
            } else {
                log("latePause: map type=" + (map == null ? "null" : map.getClass().getName()));
            }
            if (sendingMsg == null) { log("latePause: not in sendingMessages"); return false; }
            int reqId = intField(sendingMsg, "reqId");
            boolean cancelled = false;
            if (reqId != 0) {
                Method gcm = findMethod(smh.getClass(), "getConnectionsManager", new Class<?>[0]);
                if (gcm == null) {
                    log("latePause: no getConnectionsManager");
                } else {
                    Object cm = gcm.invoke(smh);
                    if (cm != null) {
                        Method cancel = findMethod(cm.getClass(), "cancelRequest", new Class<?>[]{int.class, boolean.class});
                        if (cancel != null) {
                            cancel.invoke(cm, Integer.valueOf(reqId), Boolean.TRUE);
                            cancelled = true;
                        } else {
                            log("latePause: no cancelRequest");
                        }
                    } else {
                        log("latePause: cm null");
                    }
                }
            } else {
                log("latePause: reqId=0 (no active request)");
            }
            synchronized (pausedIds) {
                if (!pausedIds.contains(id)) pausedIds.add(id);
            }
            persistPaused();
            log("latePause: OK id=" + id + " reqId=" + reqId + " cancel=" + cancelled);
            postUpdate(mo);
            return true;
        } catch (Throwable t) {
            log("latePause: " + t);
            return false;
        }
    }

    private static void hookCellTap() {
        try {
            Class<?> cls = Class.forName("org.telegram.ui.Cells.ChatMessageCell");
            Method[] methods = cls.getDeclaredMethods();
            int hooked = 0;
            for (Method m : methods) {
                String n = m.getName();
                if (!"didPressButton".equals(n) && !"didPressedButton".equals(n) && !"didClickedImage".equals(n)) continue;
                try { m.setAccessible(true); } catch (Throwable t) {}
                try {
                    XC_MethodHook.Unhook h = XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        public void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (pausedIds.isEmpty() || !enabled) return;
                                Object cell = param.thisObject;
                                Object mo = getMessageObject(cell);
                                if (mo == null) return;
                                long id = msgId(mo);
                                boolean wasPaused = pausedIds.remove(id);
                                if (wasPaused) {
                                    persistPaused();
                                    log("tap resume id=" + id);
                                    boolean firedFromQueue = requeueDeferredIfQueued(id);
                                    if (!firedFromQueue) {
                                        resume(mo);
                                    }
                                    param.setResult(null);
                                    invalidateCell(cell);
                                }
                            } catch (Throwable t2) {}
                        }
                    });
                    if (h != null) { hooks.add(h); hooked++; }
                } catch (Throwable t2) {}
            }

            // Direct onTouchEvent hook for side menu button and radial progress button taps
            Method onTouch = findDeclared(cls, "onTouchEvent", new Class<?>[]{android.view.MotionEvent.class});
            if (onTouch != null) {
                XC_MethodHook.Unhook hTouch = XposedBridge.hookMethod(onTouch, new XC_MethodHook() {
                    @Override
                    public void beforeHookedMethod(MethodHookParam param) {
                        try {
                            if (pausedIds.isEmpty() || !enabled) return;
                            android.view.MotionEvent ev = (android.view.MotionEvent) param.args[0];
                            if (ev == null) return;
                            int action = ev.getAction();
                            if (action != android.view.MotionEvent.ACTION_DOWN && action != android.view.MotionEvent.ACTION_UP) return;
                            Object cell = param.thisObject;
                            Object mo = getMessageObject(cell);
                            if (mo == null) return;
                            long id = msgId(mo);
                            if (!pausedIds.contains(id)) return;

                            float x = ev.getX();
                            float y = ev.getY();

                            // 1. Check side menu button (like channel share button)
                            RectF menuRect = new RectF();
                            if (getSideMenuRect(cell, menuRect)) {
                                float mPad = dp(10f);
                                if (x >= menuRect.left - mPad && x <= menuRect.right + mPad
                                        && y >= menuRect.top - mPad && y <= menuRect.bottom + mPad) {
                                    if (action == android.view.MotionEvent.ACTION_UP) {
                                        if (cell instanceof View) {
                                            try { ((View) cell).performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) {}
                                        }
                                        log("onTouchEvent side menu hit -> open dialog id=" + id);
                                        showPauseDialogPausedJava(mo, id, accountOf(mo));
                                    }
                                    param.setResult(Boolean.TRUE);
                                    return;
                                }
                            }

                            // 2. Check radial progress button (resume sending)
                            if (action == android.view.MotionEvent.ACTION_UP) {
                                Object rp = call0(cell, "getRadialProgress");
                                if (rp != null) {
                                    Object rect = call0(rp, "getProgressRect");
                                    if (rect instanceof RectF) {
                                        RectF r = (RectF) rect;
                                        float pad = dp(14f);
                                        if (x >= r.left - pad && x <= r.right + pad && y >= r.top - pad && y <= r.bottom + pad) {
                                            if (cell instanceof View) {
                                                try { ((View) cell).performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) {}
                                            }
                                            pausedIds.remove(id);
                                            persistPaused();
                                            log("onTouchEvent button hit -> resume id=" + id);
                                            boolean firedFromQueue = requeueDeferredIfQueued(id);
                                            if (!firedFromQueue) {
                                                resume(mo);
                                            }
                                            param.setResult(Boolean.TRUE);
                                            invalidateCell(cell);
                                        }
                                    }
                                }
                            }
                        } catch (Throwable t) {}
                    }
                });
                if (hTouch != null) { hooks.add(hTouch); hooked++; }
            }

            log("hookCellTap: hooked " + hooked);
        } catch (Throwable t) {
            log("hookCellTap: " + t);
        }
    }

    private static void hookCellDraw() {
        try {
            Class<?> cls = Class.forName("org.telegram.ui.Cells.ChatMessageCell");
            Method m = findDeclared(cls, "onDraw", new Class<?>[]{Canvas.class});
            if (m == null) { log("hookCellDraw: onDraw not found"); return; }
            XC_MethodHook.Unhook h = XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                public void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (pausedIds.isEmpty() && delayDeadlines.isEmpty()) return;
                        Object cell = param.thisObject;
                        Object mo = getMessageObject(cell);
                        if (mo == null) return;
                        long id = msgId(mo);
                        if (pausedIds.contains(id)) {
                            drawOverlay(cell, (Canvas) param.args[0]);
                        } else if (!delayDeadlines.isEmpty()) {
                            long[] dl = delayDeadlines.get(id);
                            if (dl != null) {
                                drawCountdownOverlay(cell, (Canvas) param.args[0], id, mo, dl[0], dl[1]);
                            }
                        }
                    } catch (Throwable t) {}
                }
            });
            if (h != null) { hooks.add(h); log("hookCellDraw: hooked"); }
        } catch (Throwable t) {
            log("hookCellDraw: " + t);
        }
    }

    private static void hookDeleteMessages() {
        try {
            Class<?> cls = Class.forName("org.telegram.messenger.MessagesController");
            Method[] ms = cls.getDeclaredMethods();
            int hooked = 0;
            for (Method m : ms) {
                if (!"deleteMessages".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length < 2 || pt[0] != ArrayList.class) continue;
                try { m.setAccessible(true); } catch (Throwable t) {}
                try {
                    XC_MethodHook.Unhook h = XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        public void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (pausedIds.isEmpty() || !enabled) return;
                                Object l = param.args[0];
                                if (!(l instanceof ArrayList)) return;
                                ArrayList<?> ids = (ArrayList<?>) l;
                                boolean hasLocal = false;
                                long paused = 0;
                                StringBuilder sb = null;
                                for (Object o : ids) {
                                    if (!(o instanceof Number)) continue;
                                    long v = ((Number) o).longValue();
                                    if (v < 0) hasLocal = true;
                                    if (v != 0 && pausedIds.contains(v)) paused = v;
                                    if (sb == null) sb = new StringBuilder("[").append(v);
                                    else sb.append(",").append(v);
                                }
                                String idsStr = sb == null ? "?" : (sb.append("]").toString());
                                if (paused != 0) {
                                    param.setResult(null);
                                    log("del: VETO deleteMessages ids=" + idsStr + " (paused " + paused + ") caller=" + param.method.getName());
                                } else if (hasLocal) {
                                    log("del: deleteMessages ids=" + idsStr);
                                }
                            } catch (Throwable t) {}
                        }
                    });
                    if (h != null) { hooks.add(h); hooked++; }
                } catch (Throwable t) {}
            }
            log("hookDeleteMessages: hooked " + hooked);
        } catch (Throwable t) {
            log("hookDeleteMessages: " + t);
        }
    }

    private static final String[] NC_WATCH = {
            "messagesDeleted", "messageSendError", "sendingMessagesChanged",
            "updateMessageMedia", "replaceMessagesObjects", "fileUploadFailed",
            "messageReceivedByServer"
    };

    private static final Map<String, Integer> ncIds = new HashMap<String, Integer>();

    private static void hookNotificationCenter() {
        try {
            Class<?> nc = Class.forName("org.telegram.messenger.NotificationCenter");
            for (String n : NC_WATCH) {
                try {
                    Field f = nc.getField(n);
                    ncIds.put(n, Integer.valueOf(f.getInt(null)));
                } catch (Throwable t) {}
            }
            log("ncWatch: ids=" + ncIds.size() + "/" + NC_WATCH.length);
            Method[] ms = nc.getDeclaredMethods();
            int hooked = 0;
            for (Method m : ms) {
                if (!"postNotificationName".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length < 2 || pt[0] != int.class) continue;
                try { m.setAccessible(true); } catch (Throwable t) {}
                try {
                    XC_MethodHook.Unhook h = XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        public void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (pausedIds.isEmpty() || !enabled) return;
                                int id = ((Number) param.args[0]).intValue();
                                String name = null;
                                for (Map.Entry<String, Integer> e : ncIds.entrySet()) {
                                    if (e.getValue().intValue() == id) { name = e.getKey(); break; }
                                }
                                if (name == null) return;
                                StringBuilder sb = new StringBuilder("nc: " + name);
                                for (int i = 1; i < param.args.length; i++) {
                                    sb.append(" | ").append(summarize(param.args[i]));
                                }
                                log(sb.toString());
                                if ("messagesDeleted".equals(name)) {
                                    for (int i = 1; i < param.args.length; i++) {
                                        Object a = param.args[i];
                                        if (a instanceof List) {
                                            for (Object o : (List<?>) a) {
                                                if (o instanceof Number && pausedIds.contains(((Number) o).longValue())) {
                                                    param.setResult(null);
                                                    log("nc: VETO messagesDeleted for paused id");
                                                    return;
                                                }
                                            }
                                        }
                                    }
                                }
                            } catch (Throwable t) {}
                        }
                    });
                    if (h != null) { hooks.add(h); hooked++; }
                } catch (Throwable t) {}
            }
            log("hookNotificationCenter: hooked " + hooked);
        } catch (Throwable t) {
            log("hookNotificationCenter: " + t);
        }
    }

    private static boolean isMediaVoice(Object mo) {
        if (mo == null) return false;
        return boolOf(mo, "isVoice") || boolOf(mo, "isRoundVideo");
    }

    private static void hookUploadStart() {
        try {
            Class<?> cls = Class.forName("org.telegram.messenger.FileLoader");
            Method[] ms = cls.getDeclaredMethods();
            int hooked = 0;
            for (Method m : ms) {
                if (!"uploadFile".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length < 1 || pt[0] != String.class) continue;
                try { m.setAccessible(true); } catch (Throwable t) {}
                try {
                    XC_MethodHook.Unhook h = XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        public void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (!enabled) return;
                                if (delayPref <= 0 && pausedIds.isEmpty()) return;
                                String location = (String) param.args[0];
                                if (location == null) return;
                                long id = 0;
                                int acc = -1;
                                int maxAcc = maxAccountCount();
                                for (int a = 0; a < maxAcc && id == 0; a++) {
                                    Object smh = getSmh(a);
                                    if (smh == null) continue;
                                    Field f = findField(smh.getClass(), "delayedMessages");
                                    if (f == null) continue;
                                    Object map = f.get(smh);
                                    if (!(map instanceof Map)) continue;
                                    Object list = ((Map<?, ?>) map).get(location);
                                    if (!(list instanceof ArrayList)) continue;
                                    for (Object cand : (ArrayList<?>) list) {
                                        Object o = gf(cand, "obj");
                                        if (isMediaVoice(o)) {
                                            id = msgId(o);
                                            acc = a;
                                            break;
                                        }
                                    }
                                }
                                if (id == 0) return;
                                if (pausedIds.contains(id)) {
                                    param.setResult(null);
                                    log("uploadBlock: paused id=" + id + " loc=" + location);
                                    return;
                                }
                                if (delayPref <= 0) return;
                                if (skipDelayIds.remove(id)) {
                                    log("delay: passthrough (send now) id=" + id + " loc=" + location);
                                    return;
                                }
                                synchronized (recentFire) {
                                    Long last = recentFire.get(location);
                                    if (last != null && System.currentTimeMillis() - last.longValue() < 20000L) {
                                        log("delay: passthrough (recent proceed) id=" + id + " loc=" + location);
                                        return;
                                    }
                                }
                                synchronized (deferred) {
                                    if (deferred.containsKey(id)) return;
                                    deferred.put(id, new DelayJob(param.thisObject, param.args, acc, id, 0));
                                }
                                param.setResult(null);
                                log("delay: HOLD upload id=" + id + " sec=" + delayPref + " loc=" + location);
                                scheduleFire(id);
                            } catch (Throwable t) {}
                        }
                    });
                    if (h != null) { hooks.add(h); hooked++; }
                } catch (Throwable t) {}
            }
            log("hookUploadStart: hooked " + hooked);
        } catch (Throwable t) {
            log("hookUploadStart: " + t);
        }
    }

    private static void scheduleFire(final long id) {
        try {
            long totalMs = Math.max(1000L, delayPref * 1000L);
            long deadline = System.currentTimeMillis() + totalMs;
            delayDeadlines.put(id, new long[]{deadline, totalMs});
            if (mainHandler == null) mainHandler = new Handler(Looper.getMainLooper());
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    fireDeferred(id);
                }
            }, totalMs);
        } catch (Throwable t) {
            log("delay: schedule err " + t);
        }
    }

    private static boolean fireDeferredIfQueued(long id) {
        synchronized (deferred) {
            if (!deferred.containsKey(id)) return false;
        }
        fireDeferred(id);
        return true;
    }

    // Resume from an explicit pause (cell tap, "Продолжить"/"Отправить" on the
    // paused-message dialog). If the job is still sitting in `deferred` (i.e. the
    // upload never actually started - it was paused during the pre-send delay),
    // and a delay is configured, re-arm the delay timer instead of firing the
    // upload immediately: pausing and resuming should behave like a fresh send,
    // giving the user another window to press the X again. If delay is off, or
    // the job already left `deferred` (a "late" pause, upload/network already in
    // flight), fall through to the normal immediate-resume path.
    private static boolean requeueDeferredIfQueued(long id) {
        boolean present;
        synchronized (deferred) {
            present = deferred.containsKey(id);
        }
        if (!present) return false;
        if (delayPref <= 0) {
            fireDeferred(id);
            return true;
        }
        log("delay: re-armed on resume id=" + id + " sec=" + delayPref);
        scheduleFire(id);
        return true;
    }

    private static void fireDeferred(long id) {
        // If the user paused this message (via the dialog shown during the delay
        // phase, or otherwise) while it was still sitting in `deferred`, do not
        // consume/fire the job now - leave it in the map so an explicit resume
        // (cell tap or a dialog button) can fire/requeue it later via
        // fireDeferredIfQueued/requeueDeferredIfQueued.
        synchronized (pausedIds) {
            if (pausedIds.contains(id)) {
                delayDeadlines.remove(id);
                log("delay: fire skipped (paused) id=" + id);
                return;
            }
        }
        delayDeadlines.remove(id);
        final DelayJob job;
        synchronized (deferred) {
            job = deferred.remove(id);
        }
        if (job == null) {
            // Not in `deferred` at all (already fired, or never queued) - nothing to do.
            log("delay: skipped id=" + id + " (no job in deferred)");
            return;
        }
        try {
            // Bug fix: this used to additionally require the message to already be
            // present in SendMessagesHelper.delayedMessages for the job's `location`
            // before proceeding. But while a job sits in `deferred`, the *original*
            // uploadFile call that would have populated delayedMessages was itself
            // intercepted and blocked (see hookUploadStart: param.setResult(null)
            // before Telegram's own uploadFile body ran) - so delayedMessages never
            // got an entry for it in the first place. That made this check almost
            // always false, so pressing "Отправить"/"Продолжить" during the delay
            // phase silently dropped the message instead of sending it. The presence
            // of `job` in `deferred` (removed via deferred.remove(id) above) is
            // already sufficient proof the job is live and hasn't been consumed by
            // another caller, so just proceed.
            String location = job.args.length > 0 && job.args[0] instanceof String ? (String) job.args[0] : null;
            log("delay: proceed upload id=" + id);
            if (location != null) {
                synchronized (recentFire) {
                    recentFire.put(location, Long.valueOf(System.currentTimeMillis()));
                    if (recentFire.size() > 16) recentFire.clear();
                }
            }
            Method m = findMethodByArity(job.self.getClass(), "uploadFile", job.args.length);
            if (m == null) {
                log("delay: method re-find failed id=" + id);
                return;
            }
            m.invoke(job.self, job.args);
        } catch (Throwable t) {
            log("delay: fire err " + t);
        }
    }

    private static Method findMethodByArity(Class<?> cls, String name, int arity) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals(name) && m.getParameterTypes().length == arity) {
                        try { m.setAccessible(true); } catch (Throwable t) {}
                        return m;
                    }
                }
            } catch (Throwable t) {}
        }
        return null;
    }

    private static void saveToDownloads(Object mo, boolean forceSave, final Runnable onComplete) {
        if (!forceSave && !savePref) {
            if (onComplete != null) onComplete.run();
            return;
        }
        long id = msgId(mo);
        synchronized (savedIds) {
            if (savedIds.contains(id)) {
                log("save: skip (already saved) id=" + id);
                Context ctx = appContext();
                if (ctx != null && forceSave) showToast(ctx, "Уже сохранено в Загрузки");
                if (onComplete != null) onComplete.run();
                return;
            }
            savedIds.add(id);
        }
        Object owner = gf(mo, "messageOwner");
        Object pathObj = owner == null ? null : gf(owner, "attachPath");
        if (!(pathObj instanceof String)) {
            log("save: no attachPath id=" + id);
            if (onComplete != null) onComplete.run();
            return;
        }
        final String path = (String) pathObj;
        if (path.isEmpty()) {
            log("save: empty attachPath id=" + id);
            if (onComplete != null) onComplete.run();
            return;
        }
        final File src = new File(path);
        if (!src.isFile()) {
            log("save: file missing " + path);
            if (onComplete != null) onComplete.run();
            return;
        }
        // Determine proper extension
        boolean isVoice = boolOf(mo, "isVoice");
        boolean isRound = boolOf(mo, "isRoundVideo");
        boolean isVideo = boolOf(mo, "isVideo");
        String ext;
        if (isVoice) ext = ".ogg";
        else if (isRound || isVideo) ext = ".mp4";
        else ext = ".ogg";
        final String name = "SendPause_" + System.currentTimeMillis() + ext;
        log("save: copying id=" + id + " -> Downloads/" + name);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String mime = mimeFor(name);
                    Context ctx = appContext();
                    if (ctx == null) { log("save: no context"); return; }
                    if (Build.VERSION.SDK_INT >= 29) {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                        cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                        Uri u = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                        if (u == null) { log("save: mediaStore insert null"); return; }
                        OutputStream os = ctx.getContentResolver().openOutputStream(u);
                        if (os == null) { log("save: no output stream"); return; }
                        copyFile(src, os);
                        log("save: OK " + name);
                        showToast(ctx, "Сохранено в Загрузки: " + name);
                    } else {
                        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SendPause");
                        if (!dir.exists() && !dir.mkdirs()) { log("save: cannot create dir"); return; }
                        File dst = new File(dir, name);
                        OutputStream os = new FileOutputStream(dst);
                        copyFile(src, os);
                        log("save: OK " + dst.getAbsolutePath());
                        showToast(ctx, "Сохранено в Загрузки: " + name);
                    }
                } catch (Throwable t) {
                    log("save: err " + t);
                } finally {
                    if (onComplete != null) {
                        if (mainHandler == null) mainHandler = new Handler(Looper.getMainLooper());
                        mainHandler.post(onComplete);
                    }
                }
            }
        }, "SendPause-save");
        t.start();
    }

    private static void showToast(final Context ctx, final String msg) {
        if (mainHandler == null) mainHandler = new Handler(android.os.Looper.getMainLooper());
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show();
                } catch (Throwable t) {}
            }
        });
    }

    private static void copyFile(File src, OutputStream os) throws Exception {
        InputStream is = new FileInputStream(src);
        byte[] buf = new byte[65536];
        try {
            int r;
            while ((r = is.read(buf)) > 0) {
                os.write(buf, 0, r);
            }
            os.flush();
        } finally {
            try { os.close(); } catch (Throwable t) {}
            try { is.close(); } catch (Throwable t) {}
        }
    }

    private static String mimeFor(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".ogg") || n.endsWith(".oga")) return "audio/ogg";
        if (n.endsWith(".mp4") || n.endsWith(".m4v")) return "video/mp4";
        if (n.endsWith(".m4a") || n.endsWith(".aac")) return "audio/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        return "application/octet-stream";
    }

    private static Context appContext() {
        try {
            Class<?> al = Class.forName("org.telegram.messenger.ApplicationLoader");
            Field f = al.getField("applicationContext");
            Object c = f.get(null);
            if (c instanceof Context) return (Context) c;
        } catch (Throwable t) {}
        return null;
    }

    private static String summarize(Object o) {
        if (o == null) return "null";
        if (o instanceof Number) return String.valueOf(o);
        if (o instanceof String) {
            String s = (String) o;
            return s.length() > 60 ? s.substring(0, 60) : s;
        }
        if (moClass != null && moClass.isInstance(o)) return "MO#" + msgId(o);
        if (o instanceof Object[]) {
            Object[] arr = (Object[]) o;
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < arr.length && i < 4; i++) {
                if (i > 0) sb.append(",");
                sb.append(summarize(arr[i]));
            }
            if (arr.length > 4) sb.append(",..").append(arr.length);
            return sb.append("]").toString();
        }
        if (o instanceof List) {
            List<?> l = (List<?>) o;
            StringBuilder sb = new StringBuilder("list[");
            for (int i = 0; i < l.size() && i < 6; i++) {
                if (i > 0) sb.append(",");
                sb.append(summarize(l.get(i)));
            }
            if (l.size() > 6) sb.append(",..").append(l.size());
            return sb.append("]").toString();
        }
        return o.getClass().getSimpleName();
    }

    // ============================================================
    // pause / resume
    // ============================================================

    private static boolean pause(long id, Object mo) {
        try {
            Object smh = getSmh(accountOf(mo));
            if (smh == null) { log("pause: no smh"); return false; }
            Field f = findField(smh.getClass(), "delayedMessages");
            if (f == null) { log("pause: no delayedMessages field"); return false; }
            Object map = f.get(smh);
            if (!(map instanceof Map)) { log("pause: map type=" + (map == null ? "null" : map.getClass().getName())); return false; }
            Map<?, ?> m = (Map<?, ?>) map;

            Object dm = null;
            String loc = null;
            Object listRef = null;
            Object keyRef = null;
            int idx = -1;
            for (Object e0 : m.entrySet()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) e0;
                Object v = e.getValue();
                if (!(v instanceof ArrayList)) continue;
                ArrayList<?> list = (ArrayList<?>) v;
                for (int i = 0; i < list.size(); i++) {
                    Object cand = list.get(i);
                    Object obj = gf(cand, "obj");
                    if (obj == null) continue;
                    if (gf(cand, "messageObjects") != null) continue;
                    if (msgId(obj) != id) continue;
                    dm = cand;
                    loc = (e.getKey() instanceof String) ? (String) e.getKey() : null;
                    listRef = list;
                    keyRef = e.getKey();
                    idx = i;
                    break;
                }
                if (dm != null) break;
            }
            if (dm == null) { log("pause: dm not found id=" + id + " mapSize=" + m.size() + " acc=" + accountOf(mo)); return false; }
            if (loc != null && loc.startsWith("Delayed")) { log("pause: skipped encoded key=" + loc + " id=" + id); return false; }

            ArrayList<?> list = (ArrayList<?>) listRef;
            list.remove(idx);
            if (list.isEmpty() && keyRef != null) {
                try { m.remove(keyRef); } catch (Throwable t) {}
            }

            Object uploads = gf(dm, "uploads");
            if (uploads instanceof Map) {
                for (Object op : ((Map<?, ?>) uploads).values()) {
                    try {
                        Method cm = findMethod(op.getClass(), "cancel", new Class<?>[0]);
                        if (cm != null) cm.invoke(op);
                    } catch (Throwable t) {}
                }
            }
            if (loc != null) {
                Object fl = callGetInstance("org.telegram.messenger.FileLoader", accountOf(dm));
                if (fl == null) { log("pause: no FileLoader"); }
                else {
                    Method cm = findMethod(fl.getClass(), "cancelFileUpload", new Class<?>[]{String.class, boolean.class});
                    if (cm == null) { log("pause: no cancelFileUpload"); }
                    else cm.invoke(fl, loc, Boolean.FALSE);
                }
            }
            synchronized (pausedIds) { pausedIds.add(id); }
            persistPaused();
            log("pause: OK id=" + id + " key=" + loc);
            postUpdate(mo);
            return true;
        } catch (Throwable t) {
            log("pause: " + t);
            return false;
        }
    }

    private static void resume(Object mo) {
        if (mo == null) return;
        try {
            int acc = accountOf(mo);
            Object smh = getSmh(acc);
            if (smh == null) { log("resume: no smh"); return; }

            // 1. retrySendMessage(MessageObject, boolean, long) - modern signature
            Method mRetry3 = findMethod(smh.getClass(), "retrySendMessage", new Class<?>[]{moClass != null ? moClass : mo.getClass(), boolean.class, long.class});
            if (mRetry3 != null) {
                try {
                    mRetry3.invoke(smh, mo, Boolean.FALSE, Long.valueOf(0L));
                    log("resume: retrySendMessage(3 args) OK");
                    postUpdate(mo);
                    return;
                } catch (Throwable t) {
                    log("resume: retrySendMessage(3 args) err " + t);
                }
            }

            // 2. retrySendMessage(MessageObject, boolean) - legacy signature
            Method mRetry2 = findMethod(smh.getClass(), "retrySendMessage", new Class<?>[]{moClass != null ? moClass : mo.getClass(), boolean.class});
            if (mRetry2 != null) {
                try {
                    mRetry2.invoke(smh, mo, Boolean.FALSE);
                    log("resume: retrySendMessage(2 args) OK");
                    postUpdate(mo);
                    return;
                } catch (Throwable t) {
                    log("resume: retrySendMessage(2 args) err " + t);
                }
            }

            // 3. SendMessagesHelper.SendMessageParams.of(mo) -> sendMessage(params)
            try {
                Class<?> paramsClass = Class.forName("org.telegram.messenger.SendMessagesHelper$SendMessageParams");
                Method ofMethod = paramsClass.getMethod("of", moClass != null ? moClass : mo.getClass());
                if (ofMethod != null) {
                    Object paramsObj = ofMethod.invoke(null, mo);
                    Method sendMethod = findMethod(smh.getClass(), "sendMessage", new Class<?>[]{paramsClass});
                    if (sendMethod != null) {
                        sendMethod.invoke(smh, paramsObj);
                        log("resume: sendMessage(SendMessageParams) OK");
                        postUpdate(mo);
                        return;
                    }
                }
            } catch (Throwable tParams) {}

            // 4. Fallback search
            if (invokeSend(smh, mo)) {
                log("resume: invokeSend fallback OK");
                postUpdate(mo);
            } else {
                log("resume: no send method succeeded");
            }
        } catch (Throwable t) {
            log("resume: " + t);
        }
    }

    private static boolean invokeSend(Object smh, Object mo) {
        List<Method> cands = new ArrayList<Method>();
        Object owner = gf(mo, "messageOwner");
        for (Class<?> c = smh.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Method[] ms = c.getDeclaredMethods();
                for (Method m : ms) {
                    String n = m.getName();
                    if (!"sendMessage".equals(n) && !"retrySendMessage".equals(n)) continue;
                    Class<?>[] pt = m.getParameterTypes();
                    if (pt.length < 1) continue;
                    Class<?> p0 = pt[0];
                    boolean ok0 = p0.isAssignableFrom(moClass)
                            || (owner != null && p0.isAssignableFrom(owner.getClass()));
                    if (!ok0) continue;
                    try { m.setAccessible(true); } catch (Throwable t) {}
                    cands.add(m);
                }
            } catch (Throwable t) {}
        }
        for (int score = 0; score <= 6; score++) {
            for (Method m : cands) {
                if (scoreOf(m) != score) continue;
                try {
                    m.invoke(smh, argsFor(m, mo, owner));
                    log("resume: sent via " + m.getName() + " arity=" + m.getParameterTypes().length
                            + " (" + paramTypeNames(m) + ") class=" + m.getDeclaringClass().getName());
                    return true;
                } catch (Throwable t) {
                    log("resume: " + m.getName() + " err " + t);
                }
            }
        }
        return false;
    }

    private static int scoreOf(Method m) {
        String n = m.getName();
        Class<?>[] pt = m.getParameterTypes();
        boolean moFirst = pt.length > 0 && pt[0].isAssignableFrom(moClass);
        if ("retrySendMessage".equals(n) && pt.length == 3 && moFirst) return 0;
        if ("retrySendMessage".equals(n) && pt.length == 2 && moFirst && pt[1] == boolean.class) return 1;
        if ("retrySendMessage".equals(n) && pt.length == 1 && moFirst) return 2;
        if ("sendMessage".equals(n) && pt.length == 1 && moFirst) return 3;
        if ("sendMessage".equals(n) && pt.length == 1) return 4;
        if ("retrySendMessage".equals(n)) return 5;
        return 6;
    }

    private static String paramTypeNames(Method m) {
        Class<?>[] pt = m.getParameterTypes();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pt.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(pt[i].getSimpleName());
        }
        return sb.toString();
    }

    private static Object[] argsFor(Method m, Object mo, Object owner) {
        Class<?>[] pt = m.getParameterTypes();
        Object[] args = new Object[pt.length];
        if (pt[0].isAssignableFrom(moClass)) args[0] = mo;
        else args[0] = owner;
        for (int i = 1; i < pt.length; i++) {
            Class<?> t = pt[i];
            if (t == boolean.class) args[i] = Boolean.FALSE;
            else if (t == int.class) args[i] = Integer.valueOf(0);
            else if (t == long.class) args[i] = Long.valueOf(0L);
            else args[i] = null;
        }
        return args;
    }

    private static void postUpdate(Object mo) {
        try {
            Object owner = gf(mo, "messageOwner");
            if (owner == null) return;
            Class<?> ncClass = Class.forName("org.telegram.messenger.NotificationCenter");
            Field mf;
            try { mf = ncClass.getField("updateMessageMedia"); } catch (Throwable t) { mf = null; }
            if (mf == null) return;
            int id = mf.getInt(null);
            Object nc = callGetInstance("org.telegram.messenger.NotificationCenter", accountOf(mo));
            if (nc == null) return;
            Method m = findMethod(nc.getClass(), "postNotificationName", new Class<?>[]{int.class, Object[].class});
            if (m == null) return;
            m.invoke(nc, Integer.valueOf(id), new Object[]{owner});
        } catch (Throwable t) {
            log("postUpdate: " + t);
        }
    }

    // ============================================================
    // overlay
    // ============================================================

    private static int themeColor(int fallback) {
        if (!themeChecked) {
            themeChecked = true;
            try {
                Class<?> theme = Class.forName("org.telegram.ui.ActionBar.Theme");
                Field f = findField(theme, "key_chat_outSendButton");
                if (f != null) {
                    cachedThemeOutSendKey = f.getInt(null);
                    cachedThemeGetColorInt = theme.getMethod("getColor", int.class);
                }
            } catch (Throwable t) {}
            if (cachedThemeGetColorInt == null) {
                try {
                    Class<?> theme = Class.forName("org.telegram.ui.ActionBar.Theme");
                    cachedThemeGetColorStr = theme.getMethod("getColor", String.class);
                } catch (Throwable t) {}
            }
        }
        try {
            if (cachedThemeGetColorInt != null && cachedThemeOutSendKey != Integer.MIN_VALUE) {
                Object r = cachedThemeGetColorInt.invoke(null, Integer.valueOf(cachedThemeOutSendKey));
                if (r instanceof Integer) return ((Integer) r).intValue();
            }
            if (cachedThemeGetColorStr != null) {
                Object r = cachedThemeGetColorStr.invoke(null, "chat_outSendButton");
                if (r instanceof Integer) return ((Integer) r).intValue();
            }
        } catch (Throwable t) {}
        return fallback;
    }

    private static float dp(float v) {
        if (!dpMethodChecked) {
            dpMethodChecked = true;
            try {
                Class<?> au = Class.forName("org.telegram.messenger.AndroidUtilities");
                cachedDpMethod = au.getMethod("dp", float.class);
            } catch (Throwable t) {}
        }
        try {
            if (cachedDpMethod != null) {
                Object r = cachedDpMethod.invoke(null, v);
                if (r instanceof Number) return ((Number) r).floatValue();
            }
        } catch (Throwable t) {}
        return v * 2f;
    }

    private static boolean themeOverlayKeysChecked = false;
    private static int keyOutLoader = Integer.MIN_VALUE;
    private static int keyOutMediaIcon = Integer.MIN_VALUE;
    private static int keyMediaLoaderPhoto = Integer.MIN_VALUE;
    private static int keyMediaLoaderPhotoIcon = Integer.MIN_VALUE;
    private static int keyServiceText = Integer.MIN_VALUE;
    private static String keyActionBgPaint;
    private static Method cachedCellGetThemedColor;
    private static Method cachedCellGetThemedPaint;
    private static Method cachedCellGetBgLeft;
    private static Field cachedCellLayoutHeight;
    private static boolean cellThemeMethodsChecked = false;
    private static Paint sideBtnBgFallbackPaint;
    private static Paint sideBtnIconPaint;
    private static Paint sideBtnTextPaint;
    private static Paint countdownArcPaint;
    private static Paint countdownTextPaint;
    private static RectF pauseBarRect;
    private static RectF countdownArcRect;
    private static final String SIDE_BTN_LABEL = "Опции";

    private static void ensureThemeOverlayKeys() {
        if (themeOverlayKeysChecked) return;
        themeOverlayKeysChecked = true;
        try {
            Class<?> theme = Class.forName("org.telegram.ui.ActionBar.Theme");
            keyOutLoader = getStaticInt(theme, "key_chat_outLoader", Integer.MIN_VALUE);
            keyOutMediaIcon = getStaticInt(theme, "key_chat_outMediaIcon", Integer.MIN_VALUE);
            keyMediaLoaderPhoto = getStaticInt(theme, "key_chat_mediaLoaderPhoto", Integer.MIN_VALUE);
            keyMediaLoaderPhotoIcon = getStaticInt(theme, "key_chat_mediaLoaderPhotoIcon", Integer.MIN_VALUE);
            keyServiceText = getStaticInt(theme, "key_chat_serviceText", Integer.MIN_VALUE);
            try {
                Field f = findField(theme, "key_paint_chatActionBackground");
                if (f != null) {
                    Object v = f.get(null);
                    if (v instanceof String) keyActionBgPaint = (String) v;
                }
            } catch (Throwable ignored) {}
            if (cachedThemeGetColorInt == null) {
                try {
                    cachedThemeGetColorInt = theme.getMethod("getColor", int.class);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private static int getStaticInt(Class<?> cls, String name, int fallback) {
        try {
            Field f = findField(cls, name);
            if (f != null) return f.getInt(null);
        } catch (Throwable ignored) {}
        return fallback;
    }

    private static void ensureCellThemeMethods(Object cell) {
        if (cellThemeMethodsChecked || cell == null) return;
        cellThemeMethodsChecked = true;
        Class<?> cls = cell.getClass();
        cachedCellGetThemedColor = findMethod(cls, "getThemedColor", new Class<?>[]{int.class});
        cachedCellGetThemedPaint = findMethod(cls, "getThemedPaint", new Class<?>[]{String.class});
        cachedCellGetBgLeft = findMethod(cls, "getBackgroundDrawableLeft", new Class<?>[0]);
        cachedCellLayoutHeight = findField(cls, "layoutHeight");
    }

    private static int getCellThemedColor(Object cell, int key, int fallback) {
        if (key == Integer.MIN_VALUE) return fallback;
        try {
            if (cachedCellGetThemedColor != null && cell != null) {
                Object r = cachedCellGetThemedColor.invoke(cell, Integer.valueOf(key));
                if (r instanceof Integer) return ((Integer) r).intValue();
            }
        } catch (Throwable ignored) {}
        try {
            if (cachedThemeGetColorInt != null) {
                Object r = cachedThemeGetColorInt.invoke(null, Integer.valueOf(key));
                if (r instanceof Integer) return ((Integer) r).intValue();
            }
        } catch (Throwable ignored) {}
        return fallback;
    }

    private static Paint getSideButtonBgPaint(Object cell) {
        try {
            if (cachedCellGetThemedPaint != null && keyActionBgPaint != null && cell != null) {
                Object r = cachedCellGetThemedPaint.invoke(cell, keyActionBgPaint);
                if (r instanceof Paint) return (Paint) r;
            }
        } catch (Throwable ignored) {}
        return sideBtnBgFallbackPaint;
    }

    private static boolean getSideMenuRect(Object cell, RectF out) {
        if (cell == null || out == null) return false;
        ensureOverlayPaints();
        ensureCellThemeMethods(cell);

        float pillH = dp(28f);
        float textW = sideBtnTextPaint != null ? sideBtnTextPaint.measureText(SIDE_BTN_LABEL) : dp(34f);
        float pillW = Math.max(dp(54f), textW + dp(20f));

        float right = -1f;
        try {
            if (cachedCellGetBgLeft != null) {
                Object r = cachedCellGetBgLeft.invoke(cell);
                if (r instanceof Number) {
                    right = ((Number) r).floatValue() - dp(8f);
                }
            }
        } catch (Throwable ignored) {}
        if (right < dp(36f)) {
            Object rp = call0(cell, "getRadialProgress");
            if (rp != null) {
                Object rect = call0(rp, "getProgressRect");
                if (rect instanceof RectF) {
                    right = ((RectF) rect).left - dp(24f);
                }
            }
        }
        if (right < dp(34f)) return false;

        float left = right - pillW;
        if (left < dp(4f)) {
            // Narrow screen fallback: compact 32dp circle with sliders icon
            pillW = dp(32f);
            pillH = dp(32f);
            left = Math.max(dp(2f), right - pillW);
        }

        float height = 0f;
        try {
            if (cachedCellLayoutHeight != null) {
                height = cachedCellLayoutHeight.getInt(cell);
            }
        } catch (Throwable ignored) {}
        if (height <= 0f && cell instanceof View) {
            height = ((View) cell).getMeasuredHeight();
        }
        if (height <= 0f) return false;

        float top = height - dp(39f);
        float minTop = (height - pillH) * 0.5f;
        if (top < minTop) top = minTop;
        out.set(left, top, left + pillW, top + pillH);
        return true;
    }

    private static void ensureOverlayPaints() {
        float d1 = dp(1f);
        if (overlayFillPaint == null || overlayDensity != d1) {
            overlayDensity = d1;
            overlayFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            overlayFillPaint.setStyle(Paint.Style.FILL);

            overlayStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            overlayStrokePaint.setStyle(Paint.Style.STROKE);
            overlayStrokePaint.setStrokeWidth(dp(1.5f));
            overlayStrokePaint.setColor(0x40FFFFFF);

            overlayIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            overlayIconPaint.setStyle(Paint.Style.FILL);
            overlayIconPaint.setColor(0xFFFFFFFF);

            sideBtnBgFallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            sideBtnBgFallbackPaint.setStyle(Paint.Style.FILL);
            sideBtnBgFallbackPaint.setColor(0x66000000);

            sideBtnIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            sideBtnIconPaint.setStyle(Paint.Style.FILL);
            sideBtnIconPaint.setColor(0xFFFFFFFF);

            sideBtnTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            sideBtnTextPaint.setColor(0xFFFFFFFF);
            sideBtnTextPaint.setTextSize(dp(12f));
            sideBtnTextPaint.setTextAlign(Paint.Align.CENTER);
            sideBtnTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

            countdownArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            countdownArcPaint.setStyle(Paint.Style.STROKE);
            countdownArcPaint.setStrokeWidth(dp(2.2f));
            countdownArcPaint.setStrokeCap(Paint.Cap.ROUND);

            countdownTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            countdownTextPaint.setTextAlign(Paint.Align.CENTER);
            countdownTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

            pauseBarRect = new RectF();
            countdownArcRect = new RectF();
            overlayPath = new Path();
        }
    }

    private static void drawCountdownOverlay(Object cell, Canvas canvas, long id, Object mo, long deadlineMs, long totalMs) {
        if (canvas == null) return;
        long rem = deadlineMs - System.currentTimeMillis();
        if (rem <= 0L) {
            delayDeadlines.remove(id);
            return;
        }
        Object rp = call0(cell, "getRadialProgress");
        if (rp == null) return;
        Object rect = call0(rp, "getProgressRect");
        if (!(rect instanceof RectF)) return;
        RectF r = (RectF) rect;
        if (r.width() <= 0f || r.height() <= 0f) return;

        ensureOverlayPaints();
        ensureThemeOverlayKeys();
        ensureCellThemeMethods(cell);

        boolean isRound = mo != null && boolOf(mo, "isRoundVideo");
        float cx = r.centerX();
        float cy = r.centerY();
        float inset = dp(0.5f);
        float rad = Math.max(0f, Math.min(r.width(), r.height()) / 2f - inset);
        if (rad <= 0f) return;

        int fillColor = isRound
                ? getCellThemedColor(cell, keyMediaLoaderPhoto, 0x66000000)
                : getCellThemedColor(cell, keyOutLoader, 0xFFFFFFFF);
        int fgColor = isRound
                ? getCellThemedColor(cell, keyMediaLoaderPhotoIcon, 0xFFFFFFFF)
                : getCellThemedColor(cell, keyOutMediaIcon, themeColor(0xFF4F8FF7));

        overlayFillPaint.setColor(fillColor);
        canvas.drawCircle(cx, cy, rad, overlayFillPaint);

        // Smooth shrinking countdown ring
        float arcInset = dp(2.8f);
        float arcR = Math.max(0f, rad - arcInset);
        if (arcR > 0f) {
            float frac = totalMs > 0L ? Math.min(1f, Math.max(0f, (float) rem / (float) totalMs)) : 1f;
            countdownArcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR);
            countdownArcPaint.setColor((fgColor & 0x00FFFFFF) | 0x33000000);
            canvas.drawCircle(cx, cy, arcR, countdownArcPaint);
            countdownArcPaint.setColor(fgColor);
            canvas.drawArc(countdownArcRect, -90f, -360f * frac, false, countdownArcPaint);
        }

        // Centered countdown seconds label
        int sec = (int) Math.ceil(rem / 1000.0);
        if (sec < 1) sec = 1;
        countdownTextPaint.setColor(fgColor);
        countdownTextPaint.setTextSize(rad * 0.92f);
        Paint.FontMetrics fm = countdownTextPaint.getFontMetrics();
        float textY = cy - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(String.valueOf(sec), cx, textY, countdownTextPaint);

        if (cell instanceof View) {
            ((View) cell).postInvalidateDelayed(50L);
        }
    }

    private static void drawOverlay(Object cell, Canvas canvas) {
        if (canvas == null) return;
        Object rp = call0(cell, "getRadialProgress");
        if (rp == null) return;
        Object rect = call0(rp, "getProgressRect");
        if (!(rect instanceof RectF)) return;
        RectF r = (RectF) rect;
        if (r.width() <= 0f || r.height() <= 0f) return;
        ensureOverlayPaints();
        ensureThemeOverlayKeys();
        ensureCellThemeMethods(cell);

        Object mo = getMessageObject(cell);
        boolean isRound = mo != null && boolOf(mo, "isRoundVideo");

        float cx = r.centerX();
        float cy = r.centerY();
        float inset = dp(0.5f);
        float rad = Math.max(0f, Math.min(r.width(), r.height()) / 2f - inset);
        if (rad <= 0f) return;

        // Native Telegram voice / round-video button colors (no extra border ring)
        int fillColor = isRound
                ? getCellThemedColor(cell, keyMediaLoaderPhoto, 0x66000000)
                : getCellThemedColor(cell, keyOutLoader, 0xFFFFFFFF);
        int iconColor = isRound
                ? getCellThemedColor(cell, keyMediaLoaderPhotoIcon, 0xFFFFFFFF)
                : getCellThemedColor(cell, keyOutMediaIcon, themeColor(0xFF4F8FF7));

        overlayFillPaint.setColor(fillColor);
        canvas.drawCircle(cx, cy, rad, overlayFillPaint);

        // Clean, laconic rounded pause bars (||)
        overlayIconPaint.setColor(iconColor);
        float barW = rad * 0.21f;
        float barH = rad * 0.72f;
        float gap = rad * 0.21f;
        float cornerR = barW * 0.45f;
        pauseBarRect.set(cx - gap * 0.5f - barW, cy - barH * 0.5f, cx - gap * 0.5f, cy + barH * 0.5f);
        canvas.drawRoundRect(pauseBarRect, cornerR, cornerR, overlayIconPaint);
        pauseBarRect.set(cx + gap * 0.5f, cy - barH * 0.5f, cx + gap * 0.5f + barW, cy + barH * 0.5f);
        canvas.drawRoundRect(pauseBarRect, cornerR, cornerR, overlayIconPaint);

        // Side options pill next to the bubble (analogous to channel share button)
        if (getSideMenuRect(cell, pauseBarRect)) {
            float mrad = pauseBarRect.height() * 0.5f;
            Paint bgPaint = getSideButtonBgPaint(cell);
            canvas.drawRoundRect(pauseBarRect, mrad, mrad, bgPaint);

            int fgColor = getCellThemedColor(cell, keyServiceText, 0xFFFFFFFF);
            if (pauseBarRect.width() > dp(40f) && sideBtnTextPaint != null) {
                sideBtnTextPaint.setColor(fgColor);
                Paint.FontMetrics fm = sideBtnTextPaint.getFontMetrics();
                float textY = pauseBarRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
                canvas.drawText(SIDE_BTN_LABEL, pauseBarRect.centerX(), textY, sideBtnTextPaint);
            } else {
                // Narrow screen fallback: clean 2-line sliders/tune icon
                float mcx = pauseBarRect.centerX();
                float mcy = pauseBarRect.centerY();
                sideBtnIconPaint.setColor(fgColor);
                sideBtnIconPaint.setStyle(Paint.Style.STROKE);
                sideBtnIconPaint.setStrokeWidth(dp(1.6f));
                sideBtnIconPaint.setStrokeCap(Paint.Cap.ROUND);
                float lineHalf = dp(6.5f);
                float dy = dp(3.5f);
                canvas.drawLine(mcx - lineHalf, mcy - dy, mcx + lineHalf, mcy - dy, sideBtnIconPaint);
                canvas.drawLine(mcx - lineHalf, mcy + dy, mcx + lineHalf, mcy + dy, sideBtnIconPaint);
                sideBtnIconPaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(mcx + dp(2.5f), mcy - dy, dp(2.2f), sideBtnIconPaint);
                canvas.drawCircle(mcx - dp(2.5f), mcy + dy, dp(2.2f), sideBtnIconPaint);
            }
        }
    }

    private static void invalidateCell(Object cell) {
        try {
            Method m = findMethod(cell.getClass(), "invalidate", new Class<?>[0]);
            if (m != null) m.invoke(cell);
        } catch (Throwable t) {}
    }

    // ============================================================
    // helpers
    // ============================================================

    private static long msgId(Object mo) {
        if (mo == null) return 0L;
        try {
            Object r = call0(mo, "getId");
            if (r instanceof Number) return ((Number) r).longValue();
            Object fId = gf(mo, "id");
            if (fId instanceof Number) return ((Number) fId).longValue();
            return 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static boolean boolOf(Object mo, String name) {
        try {
            Object r = call0(mo, name);
            return r instanceof Boolean && ((Boolean) r).booleanValue();
        } catch (Throwable t) {
            return false;
        }
    }

    private static int intField(Object obj, String name) {
        Field f = findField(obj.getClass(), name);
        if (f == null) return -1;
        try {
            return f.getInt(obj);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static boolean boolField(Object obj, String name) {
        Field f = findField(obj.getClass(), name);
        if (f == null) return false;
        try {
            return f.getBoolean(obj);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isPausable(Object mo) {
        if (mo == null) return false;
        // Outgoing message check
        if (!boolOf(mo, "isOut") && !boolOf(mo, "isOutOwner")) return false;
        // Direct voice or round video check
        if (boolOf(mo, "isVoice") || boolOf(mo, "isRoundVideo")) return true;
        // Fallback by MessageObject.type
        try {
            Field tf = findField(mo.getClass(), "type");
            if (tf != null) {
                int type = tf.getInt(mo);
                if (type == 2 || type == 5) return true;
            }
        } catch (Throwable t) {}
        // Fallback by messageOwner
        Object owner = gf(mo, "messageOwner");
        if (owner != null) {
            try {
                Class<?> moCls = moClass != null ? moClass : mo.getClass();
                Method mVoice = findMethod(moCls, "isVoiceMessage", new Class<?>[]{owner.getClass()});
                if (mVoice != null && Boolean.TRUE.equals(mVoice.invoke(null, owner))) return true;
                Method mRound = findMethod(moCls, "isRoundVideoMessage", new Class<?>[]{owner.getClass()});
                if (mRound != null && Boolean.TRUE.equals(mRound.invoke(null, owner))) return true;
            } catch (Throwable t) {}
        }
        return false;
    }

    private static Object getMessageObject(Object cell) {
        return call0(cell, "getMessageObject");
    }

    private static int accountOf(Object mo) {
        try {
            Object acc = gf(mo, "currentAccount");
            if (acc instanceof Number) return ((Number) acc).intValue();
        } catch (Throwable t) {}
        try {
            Class<?> uc = Class.forName("org.telegram.messenger.UserConfig");
            Field f = uc.getField("selectedAccount");
            return f.getInt(null);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static Object callGetInstance(String clsName, int acc) {
        try {
            Class<?> cls = Class.forName(clsName);
            Method m = null;
            try { m = cls.getMethod("getInstance", int.class); } catch (Throwable t) {
                m = findDeclared(cls, "getInstance", new Class<?>[]{int.class});
            }
            if (m != null) {
                Object r = m.invoke(null, Integer.valueOf(acc));
                if (r != null) return r;
            }
            try { m = cls.getMethod("getInstance"); } catch (Throwable t) {
                m = findDeclared(cls, "getInstance", new Class<?>[0]);
            }
            return m != null ? m.invoke(null) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object getSmh(int acc) {
        return callGetInstance("org.telegram.messenger.SendMessagesHelper", acc);
    }

    private static Object call0(Object obj, String name) {
        if (obj == null) return null;
        Method m = zeroArgCache.get(obj.getClass().getName() + "#" + name);
        if (m == null) {
            m = findMethod(obj.getClass(), name, new Class<?>[0]);
            if (m != null) zeroArgCache.put(obj.getClass().getName() + "#" + name, m);
        }
        if (m == null) return null;
        try {
            return m.invoke(obj);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object gf(Object obj, String name) {
        if (obj == null) return null;
        Field f = findField(obj.getClass(), name);
        if (f == null) return null;
        try {
            return f.get(obj);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method findDeclared(Class<?> cls, String name, Class<?>[] types) {
        try {
            Method m = cls.getDeclaredMethod(name, types);
            try { m.setAccessible(true); } catch (Throwable t) {}
            return m;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>[] types) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, types);
                try { m.setAccessible(true); } catch (Throwable t) {}
                return m;
            } catch (NoSuchMethodException e) {}
        }
        return null;
    }

    private static Field findField(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                try { f.setAccessible(true); } catch (Throwable t) {}
                return f;
            } catch (NoSuchFieldException e) {}
        }
        return null;
    }

    private static void log(String s) {
        try {
            Log.d(TAG, s);
        } catch (Throwable t) {}
        diag(s);
    }
}