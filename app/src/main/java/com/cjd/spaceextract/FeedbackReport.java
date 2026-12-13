package com.cjd.spaceextract;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * In-app "Report a problem" / feedback form.
 *
 * Privacy by design: this class never sends anything itself.
 * There is no account and no server. Tapping "Email report"
 * opens the user's own email app (or the share sheet) with
 * everything filled in, so the user reads and edits the exact
 * text and screenshot first and only they press Send there.
 *
 * Offline-first: the draft is auto-saved on this phone as the
 * user types, and tapping Email/Share also keeps a queued copy
 * on this phone, so a report written with no connection is
 * never lost and can be sent again later from the same form.
 */
public final class FeedbackReport {

    static final int REQ_PICK_SCREENSHOT = 7717;

    private static final String EMAIL = "carljustinedagohoy@gmail.com";
    private static final String PREFS = "feedback_report";
    private static final String KEY_DRAFT = "draft_text";
    private static final String KEY_QUEUED = "queued_text";
    private static final String KEY_QUEUED_AT = "queued_at";
    private static final String KEY_ATTACHED = "attached_name";
    private static final long MAX_SCREENSHOT_BYTES = 20L * 1024 * 1024;

    private static WeakReference<Activity> host;
    private static EditText messageField;
    private static TextView attachStatus;
    private static Button removeButton;
    private static String appName = "";
    private static String reportTitle = "Report a problem";
    private static String contextName;
    private static boolean clearing;

    private FeedbackReport() { }

    public static void show(Activity activity, String app) {
        show(activity, app, "Report a problem", null);
    }

    public static void show(Activity activity, String app,
                            String title, String context) {
        host = new WeakReference<>(activity);
        appName = app;
        reportTitle = title;
        contextName = context;

        SharedPreferences prefs = prefs(activity);
        String queued = prefs.getString(KEY_QUEUED, "");
        String draft = prefs.getString(KEY_DRAFT, "");
        String startText = !queued.isEmpty() ? queued : draft;

        final int maxScrollH = (int) (activity.getResources()
                .getDisplayMetrics().heightPixels * 0.55f);
        ScrollView scroll = new ScrollView(activity) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int capped = MeasureSpec.makeMeasureSpec(
                        maxScrollH, MeasureSpec.AT_MOST);
                super.onMeasure(widthSpec, capped);
            }
        };
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(true);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
        scroll.addView(box);

        box.addView(label(activity,
                "Nothing is sent by this app. There is no account "
                + "and no server. When you tap Email report, your "
                + "own email app opens with everything filled in "
                + "to " + EMAIL + " \u2014 you can read and edit "
                + "it there, and only you press Send. Offline is "
                + "fine: your draft is saved on this phone as you "
                + "type.", 14, false));

        if (!queued.isEmpty()) {
            long at = prefs.getLong(KEY_QUEUED_AT, 0L);
            String when = at > 0
                    ? " (saved " + DateFormat.getDateTimeInstance(
                            DateFormat.MEDIUM, DateFormat.SHORT)
                            .format(new Date(at)) + ")"
                    : "";
            TextView waiting = label(activity,
                    "A saved report is waiting on this phone" + when
                    + ". Send it again below, or clear it if you "
                    + "already sent it.", 14, true);
            waiting.setPadding(0, dp(activity, 12), 0, 0);
            box.addView(waiting);
        }

        TextView whatLabel = label(activity, "What happened?", 15, true);
        whatLabel.setPadding(0, dp(activity, 16), 0, dp(activity, 6));
        box.addView(whatLabel);

        messageField = new EditText(activity);
        messageField.setHint("What did you tap, what happened, "
                + "and what did you expect instead?");
        messageField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        messageField.setMinLines(4);
        messageField.setGravity(Gravity.TOP | Gravity.START);
        messageField.setText(startText);
        messageField.setSelection(messageField.getText().length());
        messageField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(
                    CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(
                    CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (clearing) return;
                Activity a = host == null ? null : host.get();
                if (a != null) {
                    prefs(a).edit().putString(KEY_DRAFT,
                            s.toString()).apply();
                }
            }
        });
        box.addView(messageField, fullWidth(activity, 0));

        LinearLayout attachRow = new LinearLayout(activity);
        attachRow.setOrientation(LinearLayout.HORIZONTAL);
        Button attach = pill(activity, "Attach screenshot", false, false);
        attach.setOnClickListener(v -> pickScreenshot(activity));
        attachRow.addView(attach, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        removeButton = pill(activity, "Remove", false, true);
        removeButton.setOnClickListener(v -> {
            removeScreenshot(activity);
            updateAttachUi(activity);
            toast(activity, "Screenshot removed.");
        });
        LinearLayout.LayoutParams removeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        removeLp.leftMargin = dp(activity, 8);
        attachRow.addView(removeButton, removeLp);
        LinearLayout.LayoutParams rowLp = fullWidth(activity, 10);
        box.addView(attachRow, rowLp);

        attachStatus = label(activity, "", 13, false);
        attachStatus.setPadding(0, dp(activity, 6), 0, 0);
        box.addView(attachStatus);
        updateAttachUi(activity);

        TextView autoLabel = label(activity,
                "Included automatically \u2014 check it before "
                + "you send:", 14, true);
        autoLabel.setPadding(0, dp(activity, 16), 0, dp(activity, 6));
        box.addView(autoLabel);
        TextView info = label(activity, deviceInfo(activity), 13, false);
        info.setTextIsSelectable(true);
        box.addView(info);

        Button share = pill(activity, "Share instead", false, false);
        share.setOnClickListener(v -> send(activity, false));
        box.addView(share, fullWidth(activity, 16));

        Button save = pill(activity, "Save draft on this phone", false, false);
        save.setOnClickListener(v -> {
            String text = currentText();
            prefs(activity).edit().putString(KEY_DRAFT, text).apply();
            toast(activity, text.trim().isEmpty()
                    ? "Write what happened first \u2014 the draft "
                            + "saves as you type."
                    : "Draft saved on this phone. Nothing was sent.");
        });
        box.addView(save, fullWidth(activity, 8));

        Button clear = pill(activity, "Clear saved report", false, true);
        clear.setOnClickListener(v -> clearSaved(activity));
        box.addView(clear, fullWidth(activity, 8));

        // Modern card dialog, same family standard as the rest
        // of Hatch: 24dp rounded card, capped scroll with the
        // main actions pinned below, stacked pill buttons.
        // Email report / Share / Save / Clear keep the card
        // open (exactly as before); only Close, Back or a tap
        // outside dismisses it, and dismissing never cancels
        // anything — the draft is already saved as typed.
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setElevation(dp(activity, 8));
        int cardPad = dp(activity, 22);
        card.setPadding(cardPad, cardPad, cardPad, cardPad);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title);
        tvTitle.setTextColor(themeColor(activity, R.attr.appInk));
        tvTitle.setTextSize(19);
        tvTitle.setTypeface(Typeface.create(
                tvTitle.getTypeface(), Typeface.BOLD));
        card.addView(tvTitle);

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.topMargin = dp(activity, 8);
        card.addView(scroll, scrollLp);

        Button email = pill(activity, "Email report", true, false);
        email.setOnClickListener(v -> send(activity, true));
        card.addView(email, fullWidth(activity, 14));

        FrameLayout root = new FrameLayout(activity);
        root.addView(card);

        final Dialog dialog = new Dialog(activity);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        int cardWidth = Math.min(dp(activity, 420),
                (int) (activity.getResources().getDisplayMetrics()
                        .widthPixels * 0.9f));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        card.setLayoutParams(cardLp);
        root.setPadding(dp(activity, 12), dp(activity, 12),
                dp(activity, 12), dp(activity, 12));
        root.setOnClickListener(v -> dialog.dismiss());
        card.setClickable(true);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            window.setGravity(Gravity.CENTER);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.5f);
            window.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        Button close = pill(activity, "Close", false, false);
        close.setOnClickListener(v -> dialog.dismiss());
        card.addView(close, fullWidth(activity, 10));

        Runnable cleanup = () -> {
            messageField = null;
            attachStatus = null;
            removeButton = null;
        };
        if (activity instanceof MainActivity) {
            ((MainActivity) activity).trackDialog(dialog, cleanup);
        } else {
            dialog.setOnDismissListener(d -> cleanup.run());
        }
        PressFx.attachToTree(root);
        dialog.show();
        if (PressFx.animationsEnabled()) {
            card.setAlpha(0f);
            card.setScaleX(0.94f);
            card.setScaleY(0.94f);
            card.setTranslationY(dp(activity, 12));
            card.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .translationY(0f).setDuration(220)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    /** Call from the host activity's onActivityResult. True when
     *  the result was the screenshot picker. */
    public static boolean handleActivityResult(Activity activity,
            int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_PICK_SCREENSHOT) return false;
        if (resultCode != Activity.RESULT_OK || data == null
                || data.getData() == null) {
            return true;
        }
        final Uri uri = data.getData();
        new Thread(() -> {
            File saved = copyScreenshot(activity, uri);
            activity.runOnUiThread(() -> {
                if (saved != null) {
                    prefs(activity).edit()
                            .putString(KEY_ATTACHED, saved.getName())
                            .apply();
                    updateAttachUi(activity);
                    toast(activity, "Screenshot attached. It is only "
                            + "sent if you press Send in your "
                            + "email app.");
                } else {
                    toast(activity, "That screenshot could not be "
                            + "attached. You can still send the "
                            + "report without it.");
                }
            });
        }).start();
        return true;
    }

    private static void pickScreenshot(Activity activity) {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("image/*");
        try {
            activity.startActivityForResult(pick, REQ_PICK_SCREENSHOT);
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.setType("image/*");
                activity.startActivityForResult(
                        fallback, REQ_PICK_SCREENSHOT);
            } catch (Exception e2) {
                toast(activity, "No file picker was found on "
                        + "this phone.");
            }
        }
    }

    private static File copyScreenshot(Context ctx, Uri uri) {
        try {
            String mime = ctx.getContentResolver().getType(uri);
            String ext = "jpg";
            if (mime != null) {
                if (mime.contains("png")) ext = "png";
                else if (mime.contains("webp")) ext = "webp";
                else if (mime.contains("gif")) ext = "gif";
                else if (mime.contains("jpeg") || mime.contains("jpg")) {
                    ext = "jpg";
                }
            }
            File dir = feedbackDir(ctx);
            File[] old = dir.listFiles();
            if (old != null) {
                for (File f : old) f.delete();
            }
            File out = new File(dir, "screenshot." + ext);
            try (InputStream in = ctx.getContentResolver()
                        .openInputStream(uri);
                 FileOutputStream fos = new FileOutputStream(out)) {
                if (in == null) return null;
                byte[] buf = new byte[8192];
                long total = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_SCREENSHOT_BYTES) {
                        fos.close();
                        out.delete();
                        return null;
                    }
                    fos.write(buf, 0, n);
                }
            }
            return out.length() > 0 ? out : null;
        } catch (Exception e) {
            return null;
        }
    }

    static File feedbackDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "feedback");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static File attachedFile(Context ctx) {
        String name = prefs(ctx).getString(KEY_ATTACHED, "");
        if (name.isEmpty()) return null;
        File f = new File(feedbackDir(ctx), name);
        return f.isFile() && f.length() > 0 ? f : null;
    }

    private static void removeScreenshot(Context ctx) {
        File f = attachedFile(ctx);
        if (f != null) f.delete();
        prefs(ctx).edit().remove(KEY_ATTACHED).apply();
    }

    private static void updateAttachUi(Context ctx) {
        File f = attachedFile(ctx);
        if (attachStatus != null) {
            attachStatus.setText(f == null
                    ? "No screenshot attached (optional)."
                    : "Screenshot attached: " + f.getName()
                            + " (" + Math.max(1, f.length() / 1024)
                            + " KB).");
        }
        if (removeButton != null) {
            removeButton.setVisibility(
                    f == null ? View.GONE : View.VISIBLE);
        }
    }

    private static void clearSaved(Activity activity) {
        clearing = true;
        prefs(activity).edit().remove(KEY_DRAFT)
                .remove(KEY_QUEUED).remove(KEY_QUEUED_AT).apply();
        removeScreenshot(activity);
        if (messageField != null) messageField.setText("");
        clearing = false;
        updateAttachUi(activity);
        toast(activity, "Saved report cleared from this phone.");
    }

    private static String currentText() {
        return messageField == null ? ""
                : messageField.getText().toString();
    }

    private static void send(Activity activity, boolean viaEmail) {
        String message = currentText().trim();
        if (message.isEmpty()) {
            toast(activity, "Write what happened first.");
            if (messageField != null) messageField.requestFocus();
            return;
        }
        // Queue a copy on this phone first, so the report
        // survives offline, a closed email app, or a crash.
        prefs(activity).edit()
                .putString(KEY_DRAFT, message)
                .putString(KEY_QUEUED, message)
                .putLong(KEY_QUEUED_AT, System.currentTimeMillis())
                .apply();

        File shot = attachedFile(activity);
        Intent send = new Intent(Intent.ACTION_SEND);
        if (shot != null) {
            Uri uri = FeedbackProvider.uriFor(activity, shot);
            send.setType(mimeFor(shot.getName()));
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.setClipData(ClipData.newRawUri("", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            send.setType(viaEmail ? "message/rfc822" : "text/plain");
        }
        if (viaEmail) {
            send.putExtra(Intent.EXTRA_EMAIL, new String[]{EMAIL});
        }
        send.putExtra(Intent.EXTRA_SUBJECT, subject(activity));
        send.putExtra(Intent.EXTRA_TEXT, body(activity, message, shot));
        try {
            activity.startActivity(Intent.createChooser(send,
                    viaEmail ? "Email report" : "Share report"));
            toast(activity, isOffline(activity)
                    ? "Saved on this phone. You look offline "
                            + "\u2014 your email app can hold it, "
                            + "or send it later from here."
                    : "Saved on this phone too. Review it, then "
                            + "press Send there.");
        } catch (Exception e) {
            if (viaEmail) {
                toast(activity, "No email app was found \u2014 "
                        + "try Share instead. Your report is "
                        + "saved on this phone.");
            } else {
                toast(activity, "No app to share with was found. "
                        + "Your report is saved on this phone.");
            }
        }
    }

    private static boolean isOffline(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return true;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps == null || !caps.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            // Unknown (no permission): the email app queues
            // offline mail itself, and our queued copy is saved.
            return false;
        }
    }

    private static String versionName(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private static String subject(Context ctx) {
        String base = "[" + appName + " " + versionName(ctx) + "] "
                + ("Send feedback".equals(reportTitle)
                        ? "Feedback" : "Problem report");
        return contextName == null || contextName.isEmpty()
                ? base : base + ": " + contextName;
    }

    private static String body(Context ctx, String message, File shot) {
        return "What happened:\n" + message + "\n\n---\n"
                + deviceInfo(ctx)
                + "\nScreenshot attached: "
                + (shot == null ? "no" : "yes") + "\n";
    }

    static String deviceInfo(Context ctx) {
        String version = versionName(ctx);
        long code = 0;
        try {
            PackageInfo info = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            code = Build.VERSION.SDK_INT >= 28
                    ? info.getLongVersionCode() : info.versionCode;
        } catch (Exception ignored) { }
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        StringBuilder sb = new StringBuilder();
        sb.append("App: ").append(appName).append('\n');
        if (contextName != null && !contextName.isEmpty()) {
            sb.append("About: ").append(contextName).append('\n');
        }
        sb.append("Version: ").append(version)
                .append(" (").append(code).append(")\n");
        sb.append("Package: ").append(ctx.getPackageName()).append('\n');
        sb.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT)
                .append(")\n");
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ')
                .append(Build.MODEL)
                .append(" (").append(Build.DEVICE).append(")\n");
        sb.append("Screen: ").append(dm.widthPixels).append('x')
                .append(dm.heightPixels).append(" @ ")
                .append(dm.densityDpi).append("dpi\n");
        sb.append("Language: ")
                .append(Locale.getDefault().toLanguageTag());
        return sb.toString();
    }

    private static String mimeFor(String name) {
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Stacked pill button, family standard: primary is the
     *  accent pill; soft is the quiet pill; destructive is the
     *  soft pill with error-red text. */
    private static Button pill(Context ctx, String text,
                               boolean primary, boolean destructive) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setBackgroundResource(primary
                ? R.drawable.btn_primary : R.drawable.btn_soft);
        b.setTextColor(themeColor(ctx, primary
                ? R.attr.appAccentInk
                : destructive ? R.attr.appError : R.attr.appInk));
        b.setTextSize(primary ? 17 : 16);
        b.setMinHeight(dp(ctx, primary ? 54 : 50));
        return b;
    }

    private static int themeColor(Context ctx, int attr) {
        TypedValue tv = new TypedValue();
        return ctx.getTheme().resolveAttribute(attr, tv, true)
                ? tv.data : Color.BLACK;
    }

    private static TextView label(Context ctx, String text,
                                  float size, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(size);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(
                android.R.attr.textColorPrimary, tv, true)) {
            t.setTextColor(tv.data);
        }
        return t;
    }

    private static LinearLayout.LayoutParams fullWidth(
            Context ctx, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, topDp);
        return lp;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources()
                .getDisplayMetrics().density);
    }

    private static void toast(Context ctx, String s) {
        Toast.makeText(ctx, s, Toast.LENGTH_LONG).show();
    }
}
