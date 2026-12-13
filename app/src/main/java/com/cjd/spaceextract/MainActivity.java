package com.cjd.spaceextract;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AnimationUtils;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Hatch by CJVFX — one simple screen that changes with the job:
 *   pick a file -> check what is inside -> watch progress -> see the result.
 *
 * The real work happens in ExtractionService. This screen only shows
 * the shared ExtractionState, so leaving and coming back never loses
 * or restarts the job. All text is plain, simple English.
 */
public class MainActivity extends Activity implements ExtractionState.Listener {

    private static final int REQ_PICK = 42;
    private static final int REQ_NOTIF = 43;
    private static final int REQ_TREE = 44;
    private static final int REQ_STORAGE = 45;
    private static final int REQ_PICK_MULTI = 46;
    private static final int REQ_SHIZUKU_PERM = 47;
    private static final String PREFS = ExtractionService.PREFS;
    private static final String PREF_BATTERY_DISMISSED = "battery_card_dismissed";
    private static final String PREF_DEST_TREE = "dest_tree_uri";
    private static final String PREF_BROWSE_SORT = "browse_sort"; // 0 size, 1 date, 2 name
    private static final String PREF_BROWSE_ZIP_ONLY = "browse_zip_only";
    private static final String PREF_ACCENT = "accent";
    private static final String PREF_HAPTICS = "haptics";
    private static final String PREF_ANIMATIONS = "animations";
    private static final String PREF_AUTO_UPDATE = "auto_update_check";
    private static final String PREF_WHATS_NEW_SEEN = "whats_new_seen_version";
    private static final String PREF_CRASH_SEEN = "crash_report_seen";
    private static final String PREF_GUIDE_SEEN = "guide_seen";
    private static final String DEFAULT_FOLDER = "Hatch by CJVFX";

    // The four tabs of the floating tab bar.
    private static final int TAB_HOME = 0;
    private static final int TAB_FILES = 1;
    private static final int TAB_HISTORY = 2;
    private static final int TAB_SETTINGS = 3;
    private int currentTab = TAB_HOME;
    private boolean awaitingAccess = false;
    private boolean browseNeedsRender = true;

    // Motion: shared iOS-style easing, plus bookkeeping so entrance
    // animations run once per real change (never on every refresh).
    private Interpolator easeOut;
    private final Set<View> sectionsWereVisible = new HashSet<>();
    private boolean jobBarShown = false;
    private int jobBarAnimGen = 0;
    private String lastHistoryKey = null;
    private String lastBrowseKey = null;

    // Resume-path caches. onStart/onResume and tab returns must
    // never block on disk reads or system-service probes, so the
    // saved job, the file-access status and the battery status are
    // loaded/probed on background threads and kept here; the UI
    // only ever reads these fields.
    private JobState cachedSavedJob;
    private boolean savedJobLoaded;
    private boolean savedJobLoading;
    private long savedJobStamp = Long.MIN_VALUE;
    private Boolean fileAccessCache;
    private boolean fileAccessProbing;
    private Runnable afterAccessProbe;
    private boolean batteryProbing;
    private List<File> cachedRoots;
    private Object lastDetailsBuiltFor;
    private String lastDetailsError;
    private List<ExtractionState.FileItem> lastDoneSource;

    // Built-in browser modes.
    private static final int BROWSE_NORMAL = 0;
    private static final int BROWSE_BIGGEST = 1;
    private static final int BROWSE_PICK_FOLDER = 2;

    // Views
    private ScrollView scrollContent;
    private LinearLayout contentRoot;
    private LinearLayout groupHome;
    private LinearLayout groupFiles;
    private LinearLayout groupHistory;
    private LinearLayout groupSettings;
    private MascotView mascot;
    private LinearLayout batteryCard;
    private LinearLayout sectionResume;
    private LinearLayout sectionUpdate;
    private TextView tvUpdateTitle;
    private TextView tvUpdateBody;
    private ProgressBar progressUpdate;
    private TextView tvUpdateProgress;
    private Button btnUpdateInstall;
    private Button btnUpdateSkip;
    private boolean updateDownloading;
    private TextView tvAboutVersion;
    private Button btnCheckUpdates;
    private TextView tvUpdateCheckStatus;
    private boolean updateChecking;
    private Dialog updateDialog;
    private boolean updatePopupOpen;
    private LinearLayout sectionPick;
    private LinearLayout sectionPermission;
    private LinearLayout sectionBrowse;
    private LinearLayout sectionConfirm;
    private LinearLayout sectionRunning;
    private LinearLayout sectionResult;
    private TextView tvBrowsePath;
    private TextView tvBrowseSub;
    private TextView tvBrowseBackLabel;
    private View btnBrowseBack;
    private Button btnBigMode;
    private TextView tvBrowseStatus;
    private EditText etSearch;
    private LinearLayout listBrowse;
    private Button btnSortSize;
    private Button btnSortDate;
    private Button btnSortName;
    private Button btnUseFolder;
    private Switch switchZipOnly;
    private TextView tvHistoryTotal;
    private LinearLayout listHistory;
    private LinearLayout jobBar;
    private MascotView mascotMini;
    private TextView tvJobName;
    private TextView tvJobSub;
    private Button btnJobPause;
    private final LinearLayout[] tabItems = new LinearLayout[4];
    private final ImageView[] tabIcons = new ImageView[4];
    private final TextView[] tabLabels = new TextView[4];
    private TextView tvResumeBody;
    private TextView tvLifetime;
    private Button btnAppLight;
    private Button btnAppDark;
    private Button btnAppAuto;
    private TextView tvPickedName;
    private TextView tvPickedSize;
    private TextView tvInsideSummary;
    private TextView tvInsideBiggest;
    private EditText etInsideSearch;
    private LinearLayout listInside;
    private TextView tvDestName;
    private TextView tvSpaceLine;
    private TextView tvWarn;
    private Switch switchKeep;
    private TextView tvPickError;
    private Button btnStart;
    private TextView tvPercent;
    private ProgressBar progressBar;
    private TextView tvCurrentFile;
    private TextView tvCurrentCount;
    private ProgressBar progressFile;
    private TextView tvFreed;
    private TextView tvRunDest;
    private TextView tvResultTitle;
    private TextView tvResultBody;
    private TextView tvResultWhere;
    private TextView tvDoneSummary;
    private TextView tvDoneBiggest;
    private EditText etDoneSearch;
    private LinearLayout listDone;
    private TextView tvDetails;
    private Button btnDetails;
    private TextView tvResumeTitle;
    private Button btnContinue;
    private Button btnStartOver;
    private LinearLayout sectionInsideHead;
    private LinearLayout sectionQueueList;
    private LinearLayout listQueue;
    private LinearLayout sectionKeepWrap;
    private Button btnGameDest;
    private TextView tvQueueLine;
    private Button btnRescue;
    private LinearLayout sectionGameAccess;
    private LinearLayout sectionGameList;
    private LinearLayout listGames;
    private EditText etGamesSearch;
    private TextView tvAccessRootStatus;
    private TextView tvAccessShizukuStatus;
    private TextView tvAccessPathStatus;
    private View sectionTutorialShizuku;
    private View sectionTutorialRoot;
    private TextView tvShizukuTutorialNote;
    private TextView tvRootTutorialNote;
    private Switch switchBatteryGuard;
    private Switch switchHaptics;
    private Switch switchAnimations;
    private Switch switchAutoUpdate;
    private LinearLayout accentRow;
    private TextView tvAccentName;
    private TextView tvCrashStatus;
    private boolean darkResolved;
    private ExtractionState.Status lastStatusSeen;
    private boolean pickedReadOnly;
    private boolean queueReadOnly;
    private Button btnSelectMode;
    private Button btnUseSelected;

    // Picked file (not yet started). Exactly one of pickedUri
    // (system picker) or pickedFile (built-in browser) is set.
    private Uri pickedUri;
    private File pickedFile;
    private String pickedName;
    private long pickedSize = -1;
    private List<SpaceExtractor.EntryInfo> pickedEntries;
    private String pickError;
    private int parseToken = 0;
    // Format of the picked file: "zip" (shrink engine), "7z" or
    // "rar" (plain reader). pickedListing / pickedProblem are set
    // for the plain-reader formats.
    private String pickedFormat = "zip";
    private SimpleArchive.Listing pickedListing;
    private String pickedProblem;

    // One file of a multi-file queue pick. When queuePicks is
    // non-null the confirm screen is in queue mode: one folder
    // and one Keep choice apply to every pick.
    private static class QueuePick {
        Uri uri;
        File file;
        String name;
        long size = -1;
        String format = "zip";
        List<SpaceExtractor.EntryInfo> entries;
        String problem;
        boolean parsed;
        boolean readOnly;
    }

    private List<QueuePick> queuePicks;
    private int queueParseToken = 0;

    // Destination kind: "folder" (the original choices) or "game"
    // (a game's Android/data or Android/obb folder, reached with
    // the privileged backend named by gameAccessKind).
    private String destKind = "folder";
    private String gameAccessKind;
    private String gameRootPath;
    private String gameLabel;

    // Game destination flow (access screen + game list).
    private boolean gameFlowOpen = false;
    private boolean gameListOpen = false;
    // Whether the game list was reached through the access
    // choice screen, so Back returns there instead of closing
    // the whole flow.
    private boolean gameListFromAccess = false;
    private boolean pendingShizukuPick = false;
    private List<GameRow> gameRows;
    private String gameRowsSig;
    private boolean gamesLoading = false;
    private String expandedGamePkg;

    private static class GameRow {
        GameFolders.GameRef ref;
        String appName;
        Drawable icon;
        long obbSize = -1;
        long dataSize = -1;
    }

    // Browser multi-select (queue building from My Files).
    private boolean selectMode = false;
    private final Set<String> selectedPaths = new LinkedHashSet<>();

    // What the resume card is currently offering.
    private boolean resumeIsRescueOffer = false;
    private boolean resumeIsQueueOffer = false;

    // Failed-job cache for the Rescue offer (same background-load
    // pattern as the saved job: never parsed on the UI thread).
    private JobState cachedFailedJob;
    private boolean failedJobLoaded;
    private boolean failedJobLoading;
    private long failedJobStamp = Long.MIN_VALUE;

    // Destination.
    private Uri destTreeUri;          // null = default (Downloads)
    private String destTreeName;      // display name of the picked folder
    private File destDirFile;         // destination for browser-picked ZIPs
    private boolean destDirCustomized = false; // user picked destDirFile in the browser
    private boolean pendingAutoStart = false;

    // Built-in file browser state.
    private int pendingBrowseMode = BROWSE_NORMAL;
    private int browseMode = BROWSE_NORMAL;
    private File browseDir;
    private int browseGen = 0;        // cancels stale scans/searches
    // The folder the folder-picker was opened at: Back walks up
    // to it, then returns to the confirm screen.
    private File browseEntryDir;
    // Dialogs currently up, oldest first, so Back dismisses the
    // top one instead of leaving the app.
    private final List<Dialog> openDialogs = new ArrayList<>();
    // Double-back-to-exit at the home root.
    private long exitArmedAt = 0;
    private final List<BrowseEntry> bigZipResults = new ArrayList<>();

    // One browser row's data. Size and date are captured on the
    // background thread that listed the folder, so building rows on
    // the UI thread never touches the disk.
    private static class BrowseEntry {
        final File file;
        final boolean dir;
        final long length;
        final long modified;
        // For the big-ZIP scan: the smallest free space needed to
        // open this ZIP with Hatch (its largest single file).
        // -2 = not checked yet, -1 = could not be read.
        long neededBytes = -2;

        BrowseEntry(File f) {
            file = f;
            dir = f.isDirectory();
            length = dir ? 0 : f.length();
            modified = f.lastModified();
        }
    }

    private boolean bigScanChecking = false;

    // The last folder listing, loaded in the background. Returning
    // to the Files tab renders from this instantly; a background
    // reload happens only when the folder itself changed.
    private File browseCacheDir;
    private long browseCacheDirModified = -1;
    private List<BrowseEntry> browseCache;
    private boolean browseLoading;

    // Space check result for the confirm screen.
    private boolean spaceOk = false;

    // Grouped (by-folder) renderers for the two archive file lists:
    // "What is inside" on the confirm screen and "Files" on the
    // result screen. Each keeps its own expand/search state.
    private final GroupedList insideGrouped = new GroupedList();
    private final GroupedList doneGrouped = new GroupedList();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReport.install(this);
        PressFx.setUserEnabled(prefs().getBoolean(PREF_ANIMATIONS, true));
        applyThemeFromPreference();
        setContentView(R.layout.activity_main);
        registerPredictiveBack();
        easeOut = AnimationUtils.loadInterpolator(this,
                android.R.interpolator.fast_out_slow_in);

        scrollContent = findViewById(R.id.scrollContent);
        contentRoot = findViewById(R.id.contentRoot);
        groupHome = findViewById(R.id.groupHome);
        groupFiles = findViewById(R.id.groupFiles);
        groupHistory = findViewById(R.id.groupHistory);
        groupSettings = findViewById(R.id.groupSettings);
        mascot = findViewById(R.id.mascot);
        batteryCard = findViewById(R.id.batteryCard);
        sectionResume = findViewById(R.id.sectionResume);
        sectionUpdate = findViewById(R.id.sectionUpdate);
        tvUpdateTitle = findViewById(R.id.tvUpdateTitle);
        tvUpdateBody = findViewById(R.id.tvUpdateBody);
        progressUpdate = findViewById(R.id.progressUpdate);
        tvUpdateProgress = findViewById(R.id.tvUpdateProgress);
        btnUpdateInstall = findViewById(R.id.btnUpdateInstall);
        btnUpdateSkip = findViewById(R.id.btnUpdateSkip);
        sectionPick = findViewById(R.id.sectionPick);
        sectionConfirm = findViewById(R.id.sectionConfirm);
        sectionRunning = findViewById(R.id.sectionRunning);
        sectionResult = findViewById(R.id.sectionResult);
        tvResumeBody = findViewById(R.id.tvResumeBody);
        tvLifetime = findViewById(R.id.tvLifetime);
        btnAppLight = findViewById(R.id.btnAppLight);
        btnAppDark = findViewById(R.id.btnAppDark);
        btnAppAuto = findViewById(R.id.btnAppAuto);
        tvPickedName = findViewById(R.id.tvPickedName);
        tvPickedSize = findViewById(R.id.tvPickedSize);
        tvInsideSummary = findViewById(R.id.tvInsideSummary);
        tvInsideBiggest = findViewById(R.id.tvInsideBiggest);
        etInsideSearch = findViewById(R.id.etInsideSearch);
        listInside = findViewById(R.id.listInside);
        tvDestName = findViewById(R.id.tvDestName);
        tvSpaceLine = findViewById(R.id.tvSpaceLine);
        tvWarn = findViewById(R.id.tvWarn);
        switchKeep = findViewById(R.id.switchKeep);
        tvPickError = findViewById(R.id.tvPickError);
        btnStart = findViewById(R.id.btnStart);
        tvPercent = findViewById(R.id.tvPercent);
        progressBar = findViewById(R.id.progressBar);
        tvCurrentFile = findViewById(R.id.tvCurrentFile);
        tvCurrentCount = findViewById(R.id.tvCurrentCount);
        progressFile = findViewById(R.id.progressFile);
        tvFreed = findViewById(R.id.tvFreed);
        tvRunDest = findViewById(R.id.tvRunDest);
        tvResultTitle = findViewById(R.id.tvResultTitle);
        tvResultBody = findViewById(R.id.tvResultBody);
        tvResultWhere = findViewById(R.id.tvResultWhere);
        tvDoneSummary = findViewById(R.id.tvDoneSummary);
        tvDoneBiggest = findViewById(R.id.tvDoneBiggest);
        etDoneSearch = findViewById(R.id.etDoneSearch);
        listDone = findViewById(R.id.listDone);
        tvDetails = findViewById(R.id.tvDetails);
        btnDetails = findViewById(R.id.btnDetails);
        tvResumeTitle = findViewById(R.id.tvResumeTitle);
        btnContinue = findViewById(R.id.btnContinue);
        btnStartOver = findViewById(R.id.btnStartOver);
        sectionInsideHead = findViewById(R.id.sectionInsideHead);
        sectionQueueList = findViewById(R.id.sectionQueueList);
        listQueue = findViewById(R.id.listQueue);
        sectionKeepWrap = findViewById(R.id.sectionKeepWrap);
        btnGameDest = findViewById(R.id.btnGameDest);
        tvQueueLine = findViewById(R.id.tvQueueLine);
        btnRescue = findViewById(R.id.btnRescue);
        sectionGameAccess = findViewById(R.id.sectionGameAccess);
        sectionGameList = findViewById(R.id.sectionGameList);
        listGames = findViewById(R.id.listGames);
        etGamesSearch = findViewById(R.id.etGamesSearch);
        tvAccessRootStatus = findViewById(R.id.tvAccessRootStatus);
        tvAccessShizukuStatus = findViewById(R.id.tvAccessShizukuStatus);
        tvAccessPathStatus = findViewById(R.id.tvAccessPathStatus);
        sectionTutorialShizuku = findViewById(R.id.sectionTutorialShizuku);
        sectionTutorialRoot = findViewById(R.id.sectionTutorialRoot);
        tvShizukuTutorialNote = findViewById(R.id.tvShizukuTutorialNote);
        tvRootTutorialNote = findViewById(R.id.tvRootTutorialNote);
        switchBatteryGuard = findViewById(R.id.switchBatteryGuard);
        tvAboutVersion = findViewById(R.id.tvAboutVersion);
        btnCheckUpdates = findViewById(R.id.btnCheckUpdates);
        tvUpdateCheckStatus = findViewById(R.id.tvUpdateCheckStatus);
        switchHaptics = findViewById(R.id.switchHaptics);
        switchAnimations = findViewById(R.id.switchAnimations);
        switchAutoUpdate = findViewById(R.id.switchAutoUpdate);
        accentRow = findViewById(R.id.accentRow);
        tvAccentName = findViewById(R.id.tvAccentName);
        tvCrashStatus = findViewById(R.id.tvCrashStatus);
        btnSelectMode = findViewById(R.id.btnSelectMode);
        btnUseSelected = findViewById(R.id.btnUseSelected);
        sectionPermission = findViewById(R.id.sectionPermission);
        sectionBrowse = findViewById(R.id.sectionBrowse);
        tvBrowsePath = findViewById(R.id.tvBrowsePath);
        tvBrowseSub = findViewById(R.id.tvBrowseSub);
        tvBrowseBackLabel = findViewById(R.id.tvBrowseBackLabel);
        btnBrowseBack = findViewById(R.id.btnBrowseBack);
        btnBigMode = findViewById(R.id.btnBigMode);
        tvBrowseStatus = findViewById(R.id.tvBrowseStatus);
        etSearch = findViewById(R.id.etSearch);
        listBrowse = findViewById(R.id.listBrowse);
        btnSortSize = findViewById(R.id.btnSortSize);
        btnSortDate = findViewById(R.id.btnSortDate);
        btnSortName = findViewById(R.id.btnSortName);
        btnUseFolder = findViewById(R.id.btnUseFolder);
        switchZipOnly = findViewById(R.id.switchZipOnly);
        tvHistoryTotal = findViewById(R.id.tvHistoryTotal);
        listHistory = findViewById(R.id.listHistory);
        jobBar = findViewById(R.id.jobBar);
        mascotMini = findViewById(R.id.mascotMini);
        tvJobName = findViewById(R.id.tvJobName);
        tvJobSub = findViewById(R.id.tvJobSub);
        btnJobPause = findViewById(R.id.btnJobPause);
        tabItems[TAB_HOME] = findViewById(R.id.tabItemHome);
        tabItems[TAB_FILES] = findViewById(R.id.tabItemFiles);
        tabItems[TAB_HISTORY] = findViewById(R.id.tabItemHistory);
        tabItems[TAB_SETTINGS] = findViewById(R.id.tabItemSettings);
        tabIcons[TAB_HOME] = findViewById(R.id.tabIconHome);
        tabIcons[TAB_FILES] = findViewById(R.id.tabIconFiles);
        tabIcons[TAB_HISTORY] = findViewById(R.id.tabIconHistory);
        tabIcons[TAB_SETTINGS] = findViewById(R.id.tabIconSettings);
        tabLabels[TAB_HOME] = findViewById(R.id.tabLabelHome);
        tabLabels[TAB_FILES] = findViewById(R.id.tabLabelFiles);
        tabLabels[TAB_HISTORY] = findViewById(R.id.tabLabelHistory);
        tabLabels[TAB_SETTINGS] = findViewById(R.id.tabLabelSettings);

        int accent = themeColor(R.attr.appAccent);
        int line = themeColor(R.attr.appLine);
        progressBar.setProgressTintList(ColorStateList.valueOf(accent));
        progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(line));
        progressFile.setProgressTintList(ColorStateList.valueOf(accent));
        progressFile.setProgressBackgroundTintList(ColorStateList.valueOf(line));

        findViewById(R.id.btnPick).setOnClickListener(v -> pickFile());
        findViewById(R.id.btnPickMulti).setOnClickListener(v -> pickFilesMulti());
        findViewById(R.id.rowBigZips).setOnClickListener(v -> onBrowseClicked(BROWSE_BIGGEST));
        btnStart.setOnClickListener(v -> onStartClicked());
        findViewById(R.id.btnPickOther).setOnClickListener(v -> pickFile());
        findViewById(R.id.btnChangeDest).setOnClickListener(v -> {
            if (destKindIsGame()) {
                // Back to a normal folder destination.
                destKind = "folder";
                gameRootPath = null;
                gameLabel = null;
                refreshUi();
                return;
            }
            if (queuePicks != null && queuePicks.get(0).file != null) {
                browseMode = BROWSE_PICK_FOLDER;
                browseDir = destDirFile != null && destDirFile.exists()
                        ? destDirFile : defaultDestDirFor(queuePicks.get(0).name)
                                .getParentFile();
                browseEntryDir = browseDir;
                setTab(TAB_FILES);
                return;
            }
            if (pickedFile != null) {
                // Browser-picked ZIP: choose the folder in the browser.
                browseMode = BROWSE_PICK_FOLDER;
                browseDir = destDirFile != null && destDirFile.exists()
                        ? destDirFile : defaultDestDir().getParentFile();
                browseEntryDir = browseDir;
                setTab(TAB_FILES);
            } else {
                launchTreePicker(false);
            }
        });
        findViewById(R.id.btnAllowAccess).setOnClickListener(v -> requestFileAccess());
        findViewById(R.id.btnNoAccess).setOnClickListener(v -> {
            setTab(TAB_HOME);
            pickFile();
        });
        findViewById(R.id.btnHowItWorks).setOnClickListener(v -> showGuide());
        findViewById(R.id.btnHelpGuide).setOnClickListener(v -> showGuide());
        btnBrowseBack.setOnClickListener(v -> {
            if (browseMode == BROWSE_PICK_FOLDER) {
                browseGen++;
                setTab(TAB_HOME);
            } else if (browseMode == BROWSE_BIGGEST) {
                browseMode = BROWSE_NORMAL;
                refreshUi();
            } else {
                File parent = browseDir != null ? browseDir.getParentFile() : null;
                if (parent != null) {
                    browseDir = parent;
                    etSearch.setText("");
                    renderBrowser();
                }
            }
        });
        btnBigMode.setOnClickListener(v -> {
            browseMode = BROWSE_BIGGEST;
            etSearch.setText("");
            refreshUi();
            startBigScan();
        });
        btnUseFolder.setOnClickListener(v -> {
            if (browseDir != null) {
                destDirFile = browseDir;
                destDirCustomized = true;
                Toast.makeText(this, "Files will be saved to: " + friendlyPath(browseDir),
                        Toast.LENGTH_LONG).show();
            }
            browseGen++;
            setTab(TAB_HOME);
        });
        for (int i = 0; i < tabItems.length; i++) {
            final int tab = i;
            tabItems[i].setOnClickListener(v -> setTab(tab));
        }
        jobBar.setOnClickListener(v -> setTab(TAB_HOME));
        btnJobPause.setOnClickListener(v -> {
            ExtractionState st = ExtractionState.get();
            if (st.status == ExtractionState.Status.RUNNING) {
                // Takes effect at the next file boundary; the job
                // bar then offers Resume.
                st.pauseRequested = true;
                refreshUi();
            } else {
                continueJob();
            }
        });
        btnSortSize.setOnClickListener(v -> setBrowseSort(0));
        btnSortDate.setOnClickListener(v -> setBrowseSort(1));
        btnSortName.setOnClickListener(v -> setBrowseSort(2));
        switchZipOnly.setChecked(prefs().getBoolean(PREF_BROWSE_ZIP_ONLY, true));
        switchZipOnly.setOnCheckedChangeListener((b, checked) -> {
            prefs().edit().putBoolean(PREF_BROWSE_ZIP_ONLY, checked).apply();
            if (currentTab == TAB_FILES && browseMode != BROWSE_BIGGEST) {
                if (etSearch.getText().toString().trim().isEmpty()) renderBrowser();
                else startSearch(etSearch.getText().toString().trim());
            }
        });
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (currentTab != TAB_FILES || browseMode == BROWSE_BIGGEST) return;
                String q = s.toString().trim();
                if (q.isEmpty()) {
                    browseGen++;
                    tvBrowseStatus.setVisibility(View.GONE);
                    renderBrowser();
                } else {
                    startSearch(q);
                }
            }
        });
        findViewById(R.id.btnContinue).setOnClickListener(v -> continueJob());
        findViewById(R.id.btnStartOver).setOnClickListener(v -> {
            if (resumeIsRescueOffer) {
                JobState.clearFailed(this);
                cachedFailedJob = null;
                failedJobLoaded = false;
            } else if (resumeIsQueueOffer) {
                QueueState.clear(this);
            } else {
                JobState.clear(this);
            }
            resumeIsRescueOffer = false;
            resumeIsQueueOffer = false;
            ExtractionState.get().backToIdle();
            refreshUi();
        });
        btnUpdateInstall.setOnClickListener(v -> onUpdateInstallClicked());
        btnCheckUpdates.setOnClickListener(v -> onCheckUpdatesClicked());
        btnUpdateSkip.setOnClickListener(v -> {
            UpdateCheck.Info info = UpdateCheck.pendingUpdate(this);
            if (info != null) UpdateCheck.skip(this, info.versionCode);
            refreshUi();
        });
        btnGameDest.setOnClickListener(v -> onGameDestClicked());
        btnRescue.setOnClickListener(v -> startRescue());
        findViewById(R.id.rowAccessRoot).setOnClickListener(v -> onPickRoot());
        findViewById(R.id.rowAccessShizuku).setOnClickListener(v -> onPickShizuku());
        findViewById(R.id.rowAccessPath).setOnClickListener(v -> onPickPathAccess());
        findViewById(R.id.btnShizukuGuide).setOnClickListener(v -> showTutorial(true, null));
        findViewById(R.id.btnRootGuide).setOnClickListener(v -> showTutorial(false, null));
        findViewById(R.id.btnGameBack).setOnClickListener(v -> closeGameFlow());
        findViewById(R.id.btnGameListBack).setOnClickListener(v -> closeGameFlow());
        findViewById(R.id.btnOpenShizuku).setOnClickListener(v -> openShizukuApp());
        findViewById(R.id.btnTutorialShizukuBack).setOnClickListener(v -> hideTutorials());
        findViewById(R.id.btnRootTry).setOnClickListener(v -> {
            hideTutorials();
            onPickRoot();
        });
        findViewById(R.id.btnRootShizukuGuide).setOnClickListener(v -> showTutorial(true, null));
        findViewById(R.id.btnTutorialRootBack).setOnClickListener(v -> hideTutorials());
        etGamesSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (gameListOpen) renderGames();
            }
        });
        switchBatteryGuard.setChecked(
                prefs().getBoolean(ExtractionService.PREF_BATTERY_GUARD, true));
        switchBatteryGuard.setOnCheckedChangeListener((b, checked) ->
                prefs().edit()
                        .putBoolean(ExtractionService.PREF_BATTERY_GUARD, checked).apply());
        btnSelectMode.setOnClickListener(v -> {
            selectMode = !selectMode;
            if (!selectMode) selectedPaths.clear();
            btnSelectMode.setText(selectMode ? "Done selecting" : "Select several files");
            renderBrowser();
        });
        btnUseSelected.setOnClickListener(v -> useSelectedFiles());
        rikka.shizuku.Shizuku.addRequestPermissionResultListener(
                (requestCode, grantResult) -> {
                    if (requestCode != REQ_SHIZUKU_PERM) return;
                    if (grantResult == PackageManager.PERMISSION_GRANTED
                            && pendingShizukuPick) {
                        pendingShizukuPick = false;
                        PrivAccess.setMode(this, PrivAccess.MODE_SHIZUKU);
                        Toast.makeText(this, "Shizuku is ready.", Toast.LENGTH_SHORT).show();
                        openGameList();
                    } else {
                        pendingShizukuPick = false;
                        Toast.makeText(this,
                                "Shizuku did not give permission. You can try again any time.",
                                Toast.LENGTH_LONG).show();
                        refreshAccessStatuses();
                    }
                });
        findViewById(R.id.btnAgain).setOnClickListener(v -> {
            ExtractionState.get().backToIdle();
            pickedUri = null;
            pickedFile = null;
            pickedEntries = null;
            queuePicks = null;
            refreshUi();
        });
        findViewById(R.id.btnOpenFolder).setOnClickListener(v -> openFolder());
        btnDetails.setOnClickListener(v -> {
            boolean show = tvDetails.getVisibility() != View.VISIBLE;
            tvDetails.setVisibility(show ? View.VISIBLE : View.GONE);
            btnDetails.setText(show ? "Hide details" : "See details");
        });
        findViewById(R.id.btnBattery).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        findViewById(R.id.btnBatteryLater).setOnClickListener(v -> {
            prefs().edit().putBoolean(PREF_BATTERY_DISMISSED, true).apply();
            batteryCard.setVisibility(View.GONE);
        });
        btnAppLight.setOnClickListener(v -> { haptic(v); setAppearance(1); });
        btnAppDark.setOnClickListener(v -> { haptic(v); setAppearance(2); });
        btnAppAuto.setOnClickListener(v -> { haptic(v); setAppearance(0); });
        switchHaptics.setChecked(prefs().getBoolean(PREF_HAPTICS, true));
        switchHaptics.setOnCheckedChangeListener((b, checked) -> {
            prefs().edit().putBoolean(PREF_HAPTICS, checked).apply();
            if (checked) haptic(b);
        });
        switchAnimations.setChecked(prefs().getBoolean(PREF_ANIMATIONS, true));
        switchAnimations.setOnCheckedChangeListener((b, checked) -> {
            prefs().edit().putBoolean(PREF_ANIMATIONS, checked).apply();
            PressFx.setUserEnabled(checked);
        });
        switchAutoUpdate.setChecked(prefs().getBoolean(PREF_AUTO_UPDATE, true));
        switchAutoUpdate.setOnCheckedChangeListener((b, checked) ->
                prefs().edit().putBoolean(PREF_AUTO_UPDATE, checked).apply());
        buildAccentRow();
        findViewById(R.id.btnWhatsNew).setOnClickListener(v -> showWhatsNew());
        findViewById(R.id.btnCopyCrash).setOnClickListener(v -> copyCrashReport(true));
        findViewById(R.id.btnReportProblem).setOnClickListener(v -> {
            haptic(v);
            FeedbackReport.show(this, "Hatch by CJVFX");
        });
        refreshCrashStatus();
        switchKeep.setOnCheckedChangeListener((b, checked) -> refreshConfirmTexts());

        insideGrouped.bind(listInside, tvInsideSummary, tvInsideBiggest);
        doneGrouped.bind(listDone, tvDoneSummary, tvDoneBiggest);
        etInsideSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                insideGrouped.setQuery(s.toString());
            }
        });
        etDoneSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                doneGrouped.setQuery(s.toString());
            }
        });

        // Saved destination folder, if the user picked one before.
        String savedTree = prefs().getString(PREF_DEST_TREE, null);
        if (savedTree != null) {
            destTreeUri = Uri.parse(savedTree);
            destTreeName = lookupTreeName(destTreeUri);
        }

        // iOS-style press feedback on every tappable layout view
        // (buttons, rows, tab items). Rows built later in code get
        // theirs where they are created.
        PressFx.attachToTree(findViewById(android.R.id.content));

        // The About card names the version that is really
        // installed, read from the package itself — the text
        // typed into the layout went stale once (it said 0.1
        // all through the 0.2 build).
        try {
            tvAboutVersion.setText("Version " + getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception ignored) {
        }

        refreshBatteryCard();
        refreshUi();
        handleIncomingIntent(getIntent());
        scrollContent.post(() -> {
        setupLessScrolling(new int[]{R.id.btnStart, R.id.btnPick,
                R.id.btnUseSelected, R.id.btnOpenFolder, R.id.btnAgain});
        wireToggle(R.id.btnToggleInside, R.id.boxInside,
                "Show files inside", "Hide files inside");
        wireToggle(R.id.btnToggleDone, R.id.boxDone,
                "Show files", "Hide files");
            if (!maybeShowCrashReport() && !maybeShowGuide()) {
                maybeShowWhatsNew();
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    /** Archives opened/shared from other apps, and the Quick
     *  Settings tile. Shared files may be read-only: those are
     *  kept (never shrunk) and the confirm screen says so. */
    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra(HatchTileService.EXTRA_OPEN_PICKER, false)) {
            intent.removeExtra(HatchTileService.EXTRA_OPEN_PICKER);
            setTab(TAB_HOME);
            pickFile();
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            Intent single = new Intent();
            single.setData(intent.getData());
            onActivityResult(REQ_PICK, RESULT_OK, single);
        } else if (Intent.ACTION_SEND.equals(action)) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                Intent single = new Intent();
                single.setData(uri);
                onActivityResult(REQ_PICK, RESULT_OK, single);
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (uris != null && !uris.isEmpty()) {
                if (uris.size() == 1) {
                    Intent single = new Intent();
                    single.setData(uris.get(0));
                    onActivityResult(REQ_PICK, RESULT_OK, single);
                } else {
                    Intent multi = new Intent();
                    ClipData clip = ClipData.newRawUri("archives", uris.get(0));
                    for (int i = 1; i < uris.size(); i++) {
                        clip.addItem(new ClipData.Item(uris.get(i)));
                    }
                    multi.setClipData(clip);
                    onActivityResult(REQ_PICK_MULTI, RESULT_OK, multi);
                }
            }
        }
    }

    private void haptic(View v) {
        if (v == null || !prefs().getBoolean(PREF_HAPTICS, true)) return;
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    private void hapticLong(View v) {
        if (v == null || !prefs().getBoolean(PREF_HAPTICS, true)) return;
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    @Override
    protected void onStart() {
        super.onStart();
        ExtractionState.get().addListener(this);
        mascot.setHostRunning(true);
        mascotMini.setHostRunning(true);
        // Refresh the cached statuses in the background; refreshUi()
        // below renders instantly from the caches, so coming back
        // to the app never waits on the disk or a system service.
        refreshFileAccessAsync(null);
        refreshBatteryCard();
        refreshUi();
        // A pending update whose popup has not been shown yet
        // gets it now — posted, so the window is fully back
        // before the dialog goes up.
        scrollContent.post(this::maybeShowUpdatePopup);
        // Update check: at most once a day, online only, and
        // entirely on its own thread (see UpdateCheck). A find
        // makes the update card appear on Home and, the first
        // time, pops the announcement up.
        if (prefs().getBoolean(PREF_AUTO_UPDATE, true)) {
            UpdateCheck.maybeCheck(this, () -> runOnUiThread(() -> {
                refreshUi();
                maybeShowUpdatePopup();
            }));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Coming back from the All Files Access settings screen:
        // if the user allowed it there, go straight to the browser.
        // The probe runs in the background so returning never waits.
        if (awaitingAccess && currentTab == TAB_FILES) {
            refreshFileAccessAsync(() -> {
                if (awaitingAccess && currentTab == TAB_FILES && fileAccess()) {
                    awaitingAccess = false;
                    openBrowser(pendingBrowseMode);
                }
            });
        }
    }

    @Override
    protected void onStop() {
        // The update popup belongs to the visible app; it never
        // lingers over whatever the user moved on to.
        dismissUpdatePopup();
        // The mascot never animates (or invalidates) while the app is away.
        mascot.setHostRunning(false);
        mascotMini.setHostRunning(false);
        ExtractionState.get().removeListener(this);
        super.onStop();
    }

    @Override
    public void onStateChanged() {
        runOnUiThread(() -> {
            ExtractionState.Status now = ExtractionState.get().status;
            if (now != lastStatusSeen) {
                if (now == ExtractionState.Status.DONE) {
                    hapticLong(contentRoot);
                    if (PressFx.animationsEnabled()) {
                        scrollContent.post(() -> {
                            tvResultTitle.setScaleX(0.92f);
                            tvResultTitle.setScaleY(0.92f);
                            tvResultTitle.animate().scaleX(1f).scaleY(1f)
                                    .setDuration(260).setInterpolator(easeOut).start();
                        });
                    }
                }
                else if (now == ExtractionState.Status.FAILED) haptic(contentRoot);
                if (now == ExtractionState.Status.DONE
                        || now == ExtractionState.Status.FAILED) {
                    PasswordVault.clear();
                }
                lastStatusSeen = now;
            }
            refreshUi();
            // A job that just finished (or paused) may have been
            // holding back the update popup; offer it now. While
            // the job runs this is a no-op (see UpdatePopupPolicy).
            maybeShowUpdatePopup();
        });
    }

    // ------------------------------------------------------------------
    // Background-loaded caches for the resume path
    // ------------------------------------------------------------------

    /** The unfinished job as last loaded in the background (null =
     *  none, or not loaded yet). refreshUi() reads only this field;
     *  it never reads the job file on the UI thread — for a big ZIP
     *  that file lists tens of thousands of files, and reading and
     *  parsing it on the way back into the app was enough to make
     *  the app stop responding. */
    private JobState savedJob() {
        return cachedSavedJob;
    }

    /** Reloads the saved job in the background, but only when its
     *  file actually changed (a last-modified/length stamp — no
     *  file contents are read here). While a job is running the
     *  service rewrites the file after every file; the UI does not
     *  need the saved copy then, so reloads wait for it to pause
     *  or finish. */
    private void requestSavedJobRefresh() {
        if (savedJobLoading) return;
        if (ExtractionState.get().status == ExtractionState.Status.RUNNING) return;
        long stamp = JobState.stamp(this);
        if (savedJobLoaded && stamp == savedJobStamp) return;
        savedJobLoading = true;
        new Thread(() -> {
            JobState loaded = JobState.load(MainActivity.this);
            long after = JobState.stamp(MainActivity.this);
            runOnUiThread(() -> {
                savedJobLoading = false;
                cachedSavedJob = loaded;
                savedJobLoaded = true;
                savedJobStamp = after;
                refreshUi();
            });
        }).start();
    }

    /** The failed (damaged) job kept for the Rescue offer, loaded
     *  in the background under the same stamp pattern as the
     *  saved job — its file can list tens of thousands of files,
     *  so it is never parsed on the UI thread. */
    private JobState failedJob() {
        return cachedFailedJob;
    }

    private void requestFailedJobRefresh() {
        if (failedJobLoading) return;
        if (ExtractionState.get().status == ExtractionState.Status.RUNNING) return;
        File f = new File(getFilesDir(), "failed_job_state.json");
        long stamp = f.exists() ? f.lastModified() * 31L + f.length() : -1L;
        if (failedJobLoaded && stamp == failedJobStamp) return;
        failedJobLoading = true;
        new Thread(() -> {
            JobState loaded = JobState.loadFailed(MainActivity.this);
            File after = new File(getFilesDir(), "failed_job_state.json");
            long afterStamp = after.exists()
                    ? after.lastModified() * 31L + after.length() : -1L;
            runOnUiThread(() -> {
                failedJobLoading = false;
                cachedFailedJob = loaded;
                failedJobLoaded = true;
                failedJobStamp = afterStamp;
                refreshUi();
            });
        }).start();
    }

    /** All Files Access status as last probed in the background.
     *  The probe itself (Environment.isExternalStorageManager) is a
     *  call into a system service, so the UI reads this cache; the
     *  first call before any probe has finished falls back to one
     *  direct probe (cold start only). */
    private boolean fileAccess() {
        if (fileAccessCache != null) return fileAccessCache;
        boolean v = hasFileAccess();
        fileAccessCache = v;
        return v;
    }

    private void refreshFileAccessAsync(Runnable after) {
        if (after != null) afterAccessProbe = after;
        if (fileAccessProbing) return;
        fileAccessProbing = true;
        new Thread(() -> {
            boolean v = hasFileAccess();
            runOnUiThread(() -> {
                fileAccessProbing = false;
                boolean changed = fileAccessCache == null || fileAccessCache != v;
                fileAccessCache = v;
                Runnable r = afterAccessProbe;
                afterAccessProbe = null;
                if (changed) refreshUi();
                if (r != null) r.run();
            });
        }).start();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private int themeColor(int attr) {
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(attr, tv, true)) return tv.data;
        return 0xFF000000;
    }

    // ------------------------------------------------------------------
    // Appearance (Light / Dark / Automatic)
    // ------------------------------------------------------------------

    private void applyThemeFromPreference() {
        int pref = prefs().getInt(ExtractionService.PREF_APPEARANCE, 0);
        boolean dark;
        if (pref == 2) dark = true;
        else if (pref == 1) dark = false;
        else {
            int night = getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            dark = night == Configuration.UI_MODE_NIGHT_YES;
        }
        darkResolved = dark;
        setTheme(dark ? R.style.Theme_SpaceExtract_Dark : R.style.Theme_SpaceExtract_Light);
        int accent = Accents.clamp(prefs().getInt(PREF_ACCENT, 0));
        getTheme().applyStyle(dark ? Accents.STYLES_DARK[accent]
                : Accents.STYLES_LIGHT[accent], true);
    }

    private void buildAccentRow() {
        if (accentRow == null) return;
        accentRow.removeAllViews();
        int selected = Accents.clamp(prefs().getInt(PREF_ACCENT, 0));
        tvAccentName.setText(Accents.NAMES[selected]);
        for (int i = 0; i < Accents.NAMES.length; i++) {
            final int index = i;
            View swatch = new View(this);
            int size = dp(40);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if (i > 0) lp.setMarginStart(dp(10));
            swatch.setLayoutParams(lp);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(darkResolved ? Accents.DARK[i] : Accents.LIGHT[i]);
            if (i == selected) {
                bg.setStroke(dp(3), themeColor(R.attr.appInk));
            }
            swatch.setBackground(bg);
            swatch.setContentDescription(Accents.NAMES[i] + " accent");
            swatch.setClickable(true);
            PressFx.attach(swatch);
            swatch.setOnClickListener(v -> {
                haptic(v);
                prefs().edit().putInt(PREF_ACCENT, index).apply();
                recreate();
            });
            accentRow.addView(swatch);
        }
    }

    private void setAppearance(int pref) {
        prefs().edit().putInt(ExtractionService.PREF_APPEARANCE, pref).apply();
        recreate();
    }

    private void styleAppearanceButtons() {
        int pref = prefs().getInt(ExtractionService.PREF_APPEARANCE, 0);
        styleSegButton(btnAppLight, pref == 1);
        styleSegButton(btnAppDark, pref == 2);
        styleSegButton(btnAppAuto, pref == 0);
    }

    private void styleSegButton(Button b, boolean selected) {
        if (selected) {
            b.setBackgroundResource(R.drawable.seg_selected);
            b.setTextColor(themeColor(R.attr.appInk));
        } else {
            b.setBackgroundResource(android.R.color.transparent);
            b.setTextColor(themeColor(R.attr.appInkSoft));
        }
        // When the selection actually flips, soften the swap with a
        // quick cross-fade instead of an instant pop. The tag holds
        // the last state so plain re-renders never animate.
        Boolean prev = (Boolean) b.getTag();
        if (prev != null && prev != selected && PressFx.animationsEnabled()) {
            b.animate().cancel();
            b.setAlpha(0.55f);
            b.animate().alpha(1f).setDuration(160).start();
        }
        b.setTag(selected);
    }


    // ------------------------------------------------------------------
    // What's new + crash report (both fully offline)
    // ------------------------------------------------------------------

    private int versionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** First run only: a short plain guide. Marked seen as soon as
     *  it is shown, so it appears once even if dismissed with Back;
     *  it can be re-opened any time from Home or Settings -> Help.
     *  Never interrupts a running job or a just-shared file. */
    private boolean maybeShowGuide() {
        boolean busy = ExtractionState.get().status
                        == ExtractionState.Status.RUNNING
                || pickedUri != null || pickedFile != null
                || queuePicks != null;
        if (!Friendly.shouldShowGuide(
                prefs().getBoolean(PREF_GUIDE_SEEN, false), busy)) {
            return false;
        }
        prefs().edit().putBoolean(PREF_GUIDE_SEEN, true).apply();
        showGuide();
        return true;
    }

    private void showGuide() {
        showCardDialog(Friendly.GUIDE_TITLE, Friendly.GUIDE_BODY,
                Friendly.CHOOSE_ZIP, () -> {
                    setTab(TAB_HOME);
                    pickFile();
                },
                "Close", null);
    }

    /** Empty-state button: the main action, one tap away. */
    private Button emptyStateButton(String text, Runnable action) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setBackgroundResource(R.drawable.btn_primary);
        btn.setTextColor(themeColor(R.attr.appAccentInk));
        btn.setTextSize(16);
        btn.setMinHeight(dp(52));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(v -> {
            haptic(v);
            action.run();
        });
        PressFx.attach(btn);
        return btn;
    }

    private void chooseZipFromEmptyState() {
        if (ExtractionState.get().status == ExtractionState.Status.RUNNING) {
            setTab(TAB_HOME);
            return;
        }
        setTab(TAB_HOME);
        pickFile();
    }

    private boolean maybeShowWhatsNew() {
        int seen = prefs().getInt(PREF_WHATS_NEW_SEEN, 0);
        if (seen >= versionCode()) return false;
        if (ExtractionState.get().status == ExtractionState.Status.RUNNING) return false;
        showWhatsNew();
        return true;
    }

    private void showWhatsNew() {
        prefs().edit().putInt(PREF_WHATS_NEW_SEEN, versionCode()).apply();
        String body = "\u2022 Every popup is a modern card now "
                + "\u2014 rounded, easy to read, with big stacked "
                + "buttons. The Report a problem form got the "
                + "same card: same fields, same screenshot "
                + "attach, nothing else changed.\n\n"
                + "\u2022 Cards sit in the middle of the screen, "
                + "long text scrolls inside the card, and the "
                + "buttons always stay on screen.\n\n"
                + "\u2022 Back or tapping outside a card closes "
                + "only the card. A running job is never stopped "
                + "by closing a popup \u2014 it keeps going and "
                + "Hatch tells you when it is done.\n\n"
                + "\u2022 Works offline \u2014 online just makes it "
                + "better. Opening files, password ZIPs, My Files, "
                + "History and Settings need no internet.";
        showCardDialog("What's new in Hatch v" + versionName(), body,
                "Nice", null, null, null);
    }

    private boolean maybeShowCrashReport() {
        if (!CrashReport.has(this)) return false;
        long stamp = new File(getFilesDir(), "last_crash.txt").lastModified();
        if (prefs().getLong(PREF_CRASH_SEEN, 0) == stamp) return false;
        prefs().edit().putLong(PREF_CRASH_SEEN, stamp).apply();
        showCardDialog("Hatch crashed last time",
                "Sorry about that. A crash report was saved on this phone only — "
                        + "nothing was uploaded. You can copy it and send it to the "
                        + "developer so it can be fixed. It has the app version, phone "
                        + "model and the error, never your files or passwords.",
                "Copy crash report", () -> copyCrashReport(false),
                "Not now", null);
        return true;
    }

    private void refreshCrashStatus() {
        if (tvCrashStatus == null) return;
        if (CrashReport.has(this)) {
            tvCrashStatus.setText("A crash report is saved on this phone. "
                    + "Copy it only if you want to send it — nothing is uploaded.");
            tvCrashStatus.setVisibility(View.VISIBLE);
        } else {
            tvCrashStatus.setVisibility(View.GONE);
        }
    }

    private void copyCrashReport(boolean fromSettings) {
        String report = CrashReport.read(this);
        if (report == null) {
            Toast.makeText(this, "No crash report is saved. Good news!",
                    Toast.LENGTH_LONG).show();
            refreshCrashStatus();
            return;
        }
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Hatch crash report", report));
        }
        haptic(contentRoot);
        Toast.makeText(this, "Crash report copied. Paste it wherever you like.",
                Toast.LENGTH_LONG).show();
        refreshCrashStatus();
    }


    /** Scrollable dialog body capped at about 55% of the screen, so a
     *  long Help text can never push the buttons off-screen. */
    private ScrollView dialogScroll(View content) {
        final int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
        ScrollView scroll = new ScrollView(this) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int capped = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST);
                super.onMeasure(widthSpec, capped);
            }
        };
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.addView(content);
        return scroll;
    }

    /** Every card dialog: centered card, width capped at
     *  min(420dp, 90% of the screen), 0.5 dim behind it. Back
     *  and tap-outside dismiss it, and the card itself swallows
     *  taps so only outside taps close it. Dismissing a dialog
     *  never cancels running work: the extraction service owns
     *  the job, dialogs only ever close themselves. */
    private void setupCardDialog(Dialog dialog, FrameLayout root, View card) {
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        int width = Math.min(dp(420),
                (int) (getResources().getDisplayMetrics().widthPixels * 0.9f));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        card.setLayoutParams(cardLp);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.setOnClickListener(v -> dialog.dismiss());
        card.setClickable(true);
    }

    /** Transparent full-screen window with the standard 0.5
     *  dim, so the centered card floats over the app and the
     *  keyboard resizes around it instead of covering it. */
    private void setupCardWindow(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            window.setGravity(Gravity.CENTER);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.5f);
            window.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    /** Small iOS-style card dialog used by What's new / crash / password. */
    private Dialog showCardDialog(String title, String body,
                                  String primaryText, Runnable primaryAction,
                                  String secondaryText, Runnable secondaryAction) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setElevation(dp(8));
        int pad = dp(22);
        card.setPadding(pad, pad, pad, pad);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(themeColor(R.attr.appInk));
        tvTitle.setTextSize(19);
        tvTitle.setTypeface(Typeface.create(tvTitle.getTypeface(), Typeface.BOLD));
        card.addView(tvTitle);
        TextView tvBody = new TextView(this);
        tvBody.setText(body);
        tvBody.setTextColor(themeColor(R.attr.appInkSoft));
        tvBody.setTextSize(15);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(8);
        card.addView(dialogScroll(tvBody), bodyLp);
        FrameLayout root = new FrameLayout(this);
        root.addView(card);
        final Dialog dialog = new Dialog(this);
        setupCardDialog(dialog, root, card);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        setupCardWindow(dialog);
        if (primaryText != null) {
            Button btn = new Button(this);
            btn.setText(primaryText);
            btn.setBackgroundResource(R.drawable.btn_primary);
            btn.setTextColor(themeColor(R.attr.appAccentInk));
            btn.setTextSize(17);
            btn.setMinHeight(dp(54));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(16);
            card.addView(btn, lp);
            btn.setOnClickListener(v -> {
                haptic(v);
                dialog.dismiss();
                if (primaryAction != null) primaryAction.run();
            });
        }
        if (secondaryText != null) {
            Button btn = new Button(this);
            btn.setText(secondaryText);
            btn.setBackgroundResource(R.drawable.btn_soft);
            btn.setTextColor(themeColor(R.attr.appInk));
            btn.setTextSize(16);
            btn.setMinHeight(dp(50));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(10);
            card.addView(btn, lp);
            btn.setOnClickListener(v -> {
                dialog.dismiss();
                if (secondaryAction != null) secondaryAction.run();
            });
        }
        PressFx.attachToTree(root);
        trackDialog(dialog);
        dialog.show();
        if (PressFx.animationsEnabled()) {
            card.setAlpha(0f);
            card.setScaleX(0.94f);
            card.setScaleY(0.94f);
            card.setTranslationY(dp(12));
            card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(220).setInterpolator(easeOut).start();
        }
        return dialog;
    }

    // ------------------------------------------------------------------
    // Password ZIPs (password held in memory only, never stored)
    // ------------------------------------------------------------------

    private boolean pickNeedsPassword() {
        if (queuePicks != null) {
            for (QueuePick qp : queuePicks) {
                if (SpaceExtractor.anyEncrypted(qp.entries)) return true;
            }
            return false;
        }
        return SpaceExtractor.anyEncrypted(pickedEntries);
    }

    private interface PasswordCallback {
        void onPassword(char[] password);
    }

    private void promptPassword(String message, PasswordCallback callback) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setElevation(dp(8));
        int pad = dp(22);
        card.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("This ZIP needs a password");
        title.setTextColor(themeColor(R.attr.appInk));
        title.setTextSize(19);
        title.setTypeface(Typeface.create(title.getTypeface(), Typeface.BOLD));
        card.addView(title);
        TextView body = new TextView(this);
        body.setText(message != null ? message
                : "Type the password for this ZIP. It is used only for this job, "
                + "kept in memory, and never stored. If the job is paused and the "
                + "app closes, you will be asked again.");
        body.setTextColor(themeColor(R.attr.appInkSoft));
        body.setTextSize(15);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(8);
        card.addView(dialogScroll(body), bodyLp);
        final EditText input = new EditText(this);
        input.setHint("Password");
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setTextColor(themeColor(R.attr.appInk));
        input.setHintTextColor(themeColor(R.attr.appInkSoft));
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = dp(14);
        card.addView(input, inputLp);
        FrameLayout root = new FrameLayout(this);
        root.addView(card);
        final Dialog dialog = new Dialog(this);
        setupCardDialog(dialog, root, card);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        setupCardWindow(dialog);
        Button btnOpen = new Button(this);
        btnOpen.setText("Open");
        btnOpen.setBackgroundResource(R.drawable.btn_primary);
        btnOpen.setTextColor(themeColor(R.attr.appAccentInk));
        btnOpen.setTextSize(17);
        btnOpen.setMinHeight(dp(54));
        LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        openLp.topMargin = dp(14);
        card.addView(btnOpen, openLp);
        Button btnCancel = new Button(this);
        btnCancel.setText("Cancel");
        btnCancel.setBackgroundResource(R.drawable.btn_soft);
        btnCancel.setTextColor(themeColor(R.attr.appInk));
        btnCancel.setTextSize(16);
        btnCancel.setMinHeight(dp(50));
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.topMargin = dp(10);
        card.addView(btnCancel, cancelLp);
        btnOpen.setOnClickListener(v -> {
            char[] pw = input.getText().toString().toCharArray();
            input.setText("");
            if (pw.length == 0) {
                Toast.makeText(this, "Please type the password.",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            haptic(v);
            dialog.dismiss();
            callback.onPassword(pw);
        });
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        PressFx.attachToTree(root);
        trackDialog(dialog);
        dialog.show();
        if (PressFx.animationsEnabled()) {
            card.setAlpha(0f);
            card.setTranslationY(dp(14));
            card.animate().alpha(1f).translationY(0f)
                    .setDuration(220).setInterpolator(easeOut).start();
        }
    }

    /** Verifies a password against the current pick(s) in the
     *  background. Nothing is extracted or shrunk here. */
    private void verifyPickPassword(final char[] pw, final Runnable onOk) {
        final Uri uri = pickedUri;
        final File file = pickedFile;
        final List<SpaceExtractor.EntryInfo> entries = pickedEntries;
        final List<QueuePick> queue = queuePicks;
        new Thread(() -> {
            boolean ok = true;
            try {
                if (queue != null) {
                    for (QueuePick qp : queue) {
                        if (!SpaceExtractor.anyEncrypted(qp.entries)) continue;
                        ArchiveFile raf = openArchiveForRead(qp.uri, qp.file);
                        try {
                            if (!SpaceExtractor.verifyPassword(raf, qp.entries, pw)) {
                                ok = false;
                                break;
                            }
                        } finally {
                            raf.close();
                        }
                    }
                } else if (SpaceExtractor.anyEncrypted(entries)) {
                    ArchiveFile raf = openArchiveForRead(uri, file);
                    try {
                        ok = SpaceExtractor.verifyPassword(raf, entries, pw);
                    } finally {
                        raf.close();
                    }
                }
            } catch (Exception e) {
                ok = false;
            }
            final boolean fOk = ok;
            runOnUiThread(() -> {
                if (fOk) {
                    PasswordVault.set(pw);
                    java.util.Arrays.fill(pw, '\0');
                    onOk.run();
                } else {
                    java.util.Arrays.fill(pw, '\0');
                    promptPassword("That password does not open this ZIP. "
                            + "Nothing was extracted and the ZIP was not changed. "
                            + "Please try again.",
                            next -> verifyPickPassword(next, onOk));
                }
            });
        }).start();
    }

    private ArchiveFile openArchiveForRead(Uri uri, File file) throws Exception {
        if (file != null) return new RafArchiveFile(file);
        ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
        if (pfd == null) throw new Exception("open failed");
        return new SafArchiveFile(pfd);
    }

    // ------------------------------------------------------------------
    // Picking a ZIP file
    // ------------------------------------------------------------------

    private void pickFile() {
        PasswordVault.clear();
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        // Any file type: ZIP is the main act, but 7z and RAR files
        // must be pickable too — the format is checked by its first
        // bytes after picking, and anything else gets a plain error.
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_PICK);
    }

    /** Multi-pick for the extraction queue. */
    private void pickFilesMulti() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_PICK_MULTI);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (FeedbackReport.handleActivityResult(
                this, requestCode, resultCode, data)) return;
        if (resultCode != RESULT_OK || data == null) {
            pendingAutoStart = false;
            return;
        }
        if (requestCode == REQ_PICK) {
            Uri uri = data.getData();
            if (uri == null) return;
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            pickedUri = uri;
            pickedFile = null;
            queuePicks = null;
            pickedName = "ZIP file";
            pickedSize = -1;
            pickedEntries = null;
            pickError = null;
            pickedFormat = "zip";
            pickedReadOnly = false;
            pickedListing = null;
            pickedProblem = null;
            try (Cursor c = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                    null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (ni >= 0 && !c.isNull(ni)) pickedName = c.getString(ni);
                    if (si >= 0 && !c.isNull(si)) pickedSize = c.getLong(si);
                }
            } catch (Exception ignored) {
            }
            refreshUi();
            parsePickedFile(uri);
        } else if (requestCode == REQ_PICK_MULTI) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    Uri u = data.getClipData().getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) return;
            if (uris.size() == 1) {
                // One file is just a normal pick.
                Intent single = new Intent();
                single.setData(uris.get(0));
                onActivityResult(REQ_PICK, resultCode, single);
                return;
            }
            List<QueuePick> picks = new ArrayList<>();
            for (Uri u : uris) {
                try {
                    getContentResolver().takePersistableUriPermission(u,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception ignored) {
                }
                QueuePick qp = new QueuePick();
                qp.uri = u;
                qp.name = "Archive file";
                try (Cursor c = getContentResolver().query(u,
                        new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                        null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        int si = c.getColumnIndex(OpenableColumns.SIZE);
                        if (ni >= 0 && !c.isNull(ni)) qp.name = c.getString(ni);
                        if (si >= 0 && !c.isNull(si)) qp.size = c.getLong(si);
                    }
                } catch (Exception ignored) {
                }
                picks.add(qp);
            }
            pickedUri = null;
            pickedFile = null;
            pickedEntries = null;
            queuePicks = picks;
            refreshUi();
            parseQueuePicks();
        } else if (requestCode == REQ_TREE) {
            Uri treeUri = data.getData();
            if (treeUri == null) {
                pendingAutoStart = false;
                return;
            }
            try {
                getContentResolver().takePersistableUriPermission(treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            destTreeUri = treeUri;
            destTreeName = lookupTreeName(treeUri);
            prefs().edit().putString(PREF_DEST_TREE, treeUri.toString()).apply();
            boolean auto = pendingAutoStart;
            pendingAutoStart = false;
            refreshUi();
            if (auto) askNotificationPermissionThenStart();
        }
    }

    /** What parsing one picked file produced: its format, its
     *  file list (as ZIP EntryInfos, for display), and — for the
     *  plain-reader formats — the listing and any whole-archive
     *  problem. */
    private static class ParseOutcome {
        String format = "zip";
        List<SpaceExtractor.EntryInfo> entries;
        SimpleArchive.Listing listing;
        String problem;
        String error;
    }

    /** Parses any supported archive through an ArchiveFile. The
     *  format comes from the file's first bytes, never its name. */
    private ParseOutcome parseArchive(ArchiveFile raf, String displayName) {
        ParseOutcome po = new ParseOutcome();
        try {
            byte[] head = new byte[8];
            int got = 0;
            while (got < head.length) {
                int n = raf.read(got, head, got, head.length - got);
                if (n <= 0) break;
                got += n;
            }
            int format = SimpleArchive.detectFormat(head);
            if (format == SimpleArchive.FORMAT_UNKNOWN) {
                format = SimpleArchive.detectFormatByName(displayName);
            }
            if (format == SimpleArchive.FORMAT_7Z
                    || format == SimpleArchive.FORMAT_RAR) {
                po.format = format == SimpleArchive.FORMAT_7Z ? "7z" : "rar";
                po.listing = SimpleArchive.list(raf, format);
                po.problem = po.listing.archiveProblem;
                po.entries = entryInfosOf(po.listing);
            } else {
                po.format = "zip";
                po.entries = SpaceExtractor.readCentralDirectory(raf);
            }
        } catch (Exception e) {
            po.error = e.getMessage();
        }
        return po;
    }

    private List<SpaceExtractor.EntryInfo> entryInfosOf(SimpleArchive.Listing listing) {
        List<SpaceExtractor.EntryInfo> out = new ArrayList<>();
        for (SimpleArchive.SEntry e : listing.entries) {
            SpaceExtractor.EntryInfo info = new SpaceExtractor.EntryInfo();
            info.name = e.name;
            info.uncompressedSize = e.size;
            info.directory = e.directory;
            info.crc = e.crc;
            out.add(info);
        }
        return out;
    }

    /** Reads the picked file's list in the background so the confirm
     *  screen can show what is inside and check the space. */
    private void parsePickedFile(final Uri uri) {
        final int token = ++parseToken;
        final String nameSnapshot = pickedName;
        new Thread(() -> {
            ParseOutcome po;
            boolean writable = false;
            try {
                ParcelFileDescriptor probe =
                        getContentResolver().openFileDescriptor(uri, "rw");
                if (probe != null) {
                    writable = true;
                    probe.close();
                }
            } catch (Exception ignored) {
            }
            final boolean fWritable = writable;
            try {
                ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
                if (pfd == null) throw new Exception("open failed");
                SafArchiveFile raf = new SafArchiveFile(pfd);
                try {
                    po = parseArchive(raf, nameSnapshot);
                } finally {
                    try { raf.close(); } catch (Exception ignored) { }
                }
            } catch (Exception e) {
                po = new ParseOutcome();
                po.error = "open failed";
            }
            if (po.error != null) {
                po.error = "This file does not look like a ZIP, 7z or RAR file, or it "
                        + "cannot be read here. Please pick an archive file saved on this phone.";
            }
            final ParseOutcome fPo = po;
            runOnUiThread(() -> {
                if (token != parseToken) return; // a newer pick replaced this one
                pickedFormat = fPo.format;
                pickedEntries = fPo.entries;
                pickedListing = fPo.listing;
                pickedProblem = fPo.problem;
                pickError = fPo.error;
                pickedReadOnly = !fWritable && "zip".equals(fPo.format);
                refreshUi();
            });
        }).start();
    }

    // ------------------------------------------------------------------
    // All Files Access + built-in file browser
    // ------------------------------------------------------------------

    private boolean hasFileAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void onBrowseClicked(int mode) {
        pendingBrowseMode = mode;
        boolean access = hasFileAccess();
        fileAccessCache = access;
        if (access) {
            openBrowser(mode);
        } else {
            // The My Files tab shows the friendly explanation first;
            // the system screen comes after the user taps Allow.
            awaitingAccess = true;
            setTab(TAB_FILES);
        }
    }

    private void requestFileAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception ignored) {
                refreshUi();
            }
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                    REQ_STORAGE);
        }
    }

    private void openBrowser(int mode) {
        browseMode = mode;
        browseGen++;
        currentTab = TAB_FILES;
        scrollContent.scrollTo(0, 0);
        etSearch.setText("");
        if (mode == BROWSE_BIGGEST) {
            refreshUi();
            startBigScan();
        } else {
            if (browseDir == null || !browseDir.isDirectory()) {
                browseDir = Environment.getExternalStorageDirectory();
            }
            refreshUi();
        }
        animateGroupIn(groupFiles);
    }

    /** Storage roots the browser can start from (internal + SD cards).
     *  Computed once and cached: asking the system for these goes
     *  through the storage service, and the browser asks on every
     *  render. */
    private List<File> storageRoots() {
        if (cachedRoots != null) return cachedRoots;
        LinkedHashSet<File> roots = new LinkedHashSet<>();
        File primary = Environment.getExternalStorageDirectory();
        if (primary != null) roots.add(primary);
        try {
            File[] dirs = getExternalFilesDirs(null);
            if (dirs != null) {
                for (File d : dirs) {
                    File p = d;
                    while (p != null && p.getParentFile() != null
                            && !"Android".equals(p.getParentFile().getName())) {
                        p = p.getParentFile();
                    }
                    if (p != null && p.getParentFile() != null
                            && "Android".equals(p.getParentFile().getName())) {
                        roots.add(p.getParentFile().getParentFile());
                    }
                }
            }
        } catch (Exception ignored) {
        }
        cachedRoots = new ArrayList<>(roots);
        return cachedRoots;
    }

    /** "Internal storage / Download" style path for display. */
    private String friendlyPath(File f) {
        if (f == null) return "";
        String path = f.getAbsolutePath();
        File primary = Environment.getExternalStorageDirectory();
        String rootPath = primary != null ? primary.getAbsolutePath() : "/storage/emulated/0";
        if (path.equals(rootPath)) return "Internal storage";
        if (path.startsWith(rootPath + "/")) {
            return "Internal storage / " + path.substring(rootPath.length() + 1).replace('/', ' ');
        }
        if (path.startsWith("/storage/")) {
            String rest = path.substring("/storage/".length());
            int slash = rest.indexOf('/');
            if (slash > 0) {
                return "SD card / " + rest.substring(slash + 1).replace('/', ' ');
            }
            return "SD card";
        }
        return path;
    }

    private File defaultDestDir() {
        File downloads = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        return new File(new File(downloads, DEFAULT_FOLDER), zipBase());
    }

    private String destDisplayPath() {
        if (destDirFile == null) return "";
        if (!destDirCustomized) {
            return "Downloads / " + DEFAULT_FOLDER + " / " + zipBase();
        }
        return friendlyPath(destDirFile);
    }

    private void setBrowseSort(int sort) {
        prefs().edit().putInt(PREF_BROWSE_SORT, sort).apply();
        if (currentTab != TAB_FILES) return;
        if (browseMode == BROWSE_BIGGEST) {
            sortEntries(bigZipResults, sort);
            renderBrowser();
        } else if (!etSearch.getText().toString().trim().isEmpty()) {
            startSearch(etSearch.getText().toString().trim());
        } else {
            renderBrowser();
        }
    }

    private void styleSortButtons() {
        int sort = prefs().getInt(PREF_BROWSE_SORT, 2);
        styleSegButton(btnSortSize, sort == 0);
        styleSegButton(btnSortDate, sort == 1);
        styleSegButton(btnSortName, sort == 2);
    }

    /** Sorts browser rows by the size/date captured when they were
     *  listed — sorting never stats a file on the UI thread. */
    private void sortEntries(List<BrowseEntry> entries, int sort) {
        if (sort == 0) {
            entries.sort(Comparator.comparingLong((BrowseEntry e) -> e.length).reversed());
        } else if (sort == 1) {
            entries.sort(Comparator.comparingLong((BrowseEntry e) -> e.modified).reversed());
        } else {
            entries.sort(Comparator.comparing(e -> e.file.getName().toLowerCase(Locale.US)));
        }
    }

    private boolean isZip(File f) {
        return f.getName().toLowerCase(Locale.US).endsWith(".zip");
    }

    /** Any archive the app can open: ZIP, 7z or RAR. */
    private boolean isArchiveFile(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        return n.endsWith(".zip") || n.endsWith(".7z") || n.endsWith(".rar");
    }

    /** Fades the browser list in when the folder or mode changed;
     *  plain re-renders (sort, filter) stay still. */
    private void animateBrowseIfChanged(String key) {
        if (key.equals(lastBrowseKey)) return;
        lastBrowseKey = key;
        if (!PressFx.animationsEnabled()) return;
        listBrowse.animate().cancel();
        listBrowse.setAlpha(0f);
        listBrowse.setTranslationX(dp(14));
        listBrowse.animate().alpha(1f).translationX(0f)
                .setDuration(200).setInterpolator(easeOut).start();
    }

    private void renderBrowser() {
        String browseKey = browseMode + "|"
                + (browseDir != null ? browseDir.getAbsolutePath() : "");
        styleSortButtons();
        btnUseFolder.setVisibility(browseMode == BROWSE_PICK_FOLDER ? View.VISIBLE : View.GONE);
        btnBigMode.setVisibility(browseMode == BROWSE_NORMAL ? View.VISIBLE : View.GONE);
        btnSelectMode.setVisibility(browseMode == BROWSE_PICK_FOLDER
                ? View.GONE : View.VISIBLE);
        boolean showUseSelected = selectMode && !selectedPaths.isEmpty()
                && browseMode != BROWSE_PICK_FOLDER;
        btnUseSelected.setVisibility(showUseSelected ? View.VISIBLE : View.GONE);
        if (showUseSelected) {
            btnUseSelected.setText("Use these files (" + selectedPaths.size() + ")");
        }
        etSearch.setVisibility(browseMode == BROWSE_BIGGEST ? View.GONE : View.VISIBLE);
        listBrowse.removeAllViews();

        if (browseMode == BROWSE_BIGGEST) {
            tvBrowsePath.setText("Biggest ZIP files");
            tvBrowseSub.setText("");
            tvBrowseBackLabel.setText("Back");
            btnBrowseBack.setVisibility(View.VISIBLE);
            int shown = 0;
            for (BrowseEntry e : bigZipResults) {
                if (shown++ >= 100) break;
                if (shown > 1) listBrowse.addView(hairline(0));
                listBrowse.addView(browseRow(e, friendlyPath(e.file.getParentFile())));
            }
            if (bigZipResults.isEmpty() && tvBrowseStatus.getVisibility() != View.VISIBLE) {
                tvBrowseStatus.setText("No ZIP files were found on this phone.");
                tvBrowseStatus.setVisibility(View.VISIBLE);
                listBrowse.addView(emptyStateButton(Friendly.CHOOSE_ZIP,
                        this::chooseZipFromEmptyState));
            }
            animateBrowseIfChanged(browseKey);
            return;
        }

        if (browseDir == null || !browseDir.isDirectory()) {
            browseDir = Environment.getExternalStorageDirectory();
        }
        // iOS-style navigation: the folder is the large title, the
        // Back control names the folder it goes back to.
        String friendly = friendlyPath(browseDir);
        boolean atRoot = isStorageRoot(browseDir);
        if (browseMode == BROWSE_PICK_FOLDER) {
            tvBrowsePath.setText("Choose a folder");
            tvBrowseSub.setText(friendly);
            tvBrowseBackLabel.setText("Back");
            btnBrowseBack.setVisibility(View.VISIBLE);
        } else {
            tvBrowsePath.setText(atRoot ? friendly : browseDir.getName());
            tvBrowseSub.setText(atRoot ? "" : friendly);
            File parent = browseDir.getParentFile();
            boolean canUp = parent != null && parent.getParentFile() != null;
            btnBrowseBack.setVisibility(canUp ? View.VISIBLE : View.GONE);
            if (canUp) {
                tvBrowseBackLabel.setText(isStorageRoot(parent)
                        ? friendlyPath(parent) : parent.getName());
            }
        }

        // The folder's contents come from the background-loaded
        // cache — the UI thread never lists a folder itself, so
        // opening the tab or coming back to the app renders the
        // rows the user last saw, instantly. A folder never listed
        // yet shows a brief loading note; a folder whose contents
        // changed while we were away (its own modified time moved)
        // still renders from the cache and reloads quietly behind
        // it, swapping the rows only if the reload lands.
        boolean haveCache = browseCache != null && browseDir.equals(browseCacheDir);
        if (!haveCache) {
            tvBrowseStatus.setText("Loading…");
            tvBrowseStatus.setVisibility(View.VISIBLE);
            loadBrowseDirAsync();
            animateBrowseIfChanged(browseKey);
            return;
        }
        if (browseDir.lastModified() != browseCacheDirModified) {
            loadBrowseDirAsync();
        }
        boolean zipOnly = switchZipOnly.isChecked();
        List<BrowseEntry> dirs = new ArrayList<>();
        List<BrowseEntry> files = new ArrayList<>();
        for (BrowseEntry e : browseCache) {
            if (e.dir) dirs.add(e);
            else if (!zipOnly || isArchiveFile(e.file)) files.add(e);
        }
        dirs.sort(Comparator.comparing(e -> e.file.getName().toLowerCase(Locale.US)));
        sortEntries(files, prefs().getInt(PREF_BROWSE_SORT, 2));
        boolean firstRow = true;
        for (BrowseEntry d : dirs) {
            if (!firstRow) listBrowse.addView(hairline(0));
            firstRow = false;
            listBrowse.addView(browseRow(d, null));
        }
        for (BrowseEntry f : files) {
            if (!firstRow) listBrowse.addView(hairline(0));
            firstRow = false;
            listBrowse.addView(browseRow(f, null));
        }
        if (dirs.isEmpty() && files.isEmpty()) {
            tvBrowseStatus.setText(browseMode == BROWSE_PICK_FOLDER
                    ? "This folder is empty. You can still save files here "
                            + "with \"Use this folder\"."
                    : zipOnly
                    ? "No archive files here. Turn off \"Archive files "
                            + "only\" to see everything, or choose a ZIP "
                            + "from anywhere on your phone."
                    : "This folder is empty.");
            tvBrowseStatus.setVisibility(View.VISIBLE);
            if (browseMode != BROWSE_PICK_FOLDER) {
                listBrowse.addView(emptyStateButton(Friendly.CHOOSE_ZIP,
                        this::chooseZipFromEmptyState));
            }
        } else {
            tvBrowseStatus.setVisibility(View.GONE);
        }
        animateBrowseIfChanged(browseKey);
    }

    /** Lists the current folder on a background thread (names,
     *  sizes, dates all captured there) and swaps the result into
     *  the cache. One load at a time; a load for a folder the user
     *  has already left is dropped by the generation check. */
    private void loadBrowseDirAsync() {
        if (browseLoading || browseDir == null) return;
        browseLoading = true;
        final File dir = browseDir;
        final int gen = browseGen;
        new Thread(() -> {
            File[] children = dir.listFiles();
            List<BrowseEntry> entries = new ArrayList<>();
            if (children != null) {
                for (File c : children) {
                    if (c.getName().startsWith(".")) continue;
                    entries.add(new BrowseEntry(c));
                }
            }
            final List<BrowseEntry> fEntries = entries;
            final long fModified = dir.lastModified();
            runOnUiThread(() -> {
                browseLoading = false;
                if (gen != browseGen) return;
                browseCacheDir = dir;
                browseCacheDirModified = fModified;
                browseCache = fEntries;
                if (currentTab == TAB_FILES && browseMode != BROWSE_BIGGEST
                        && etSearch.getText().toString().trim().isEmpty()) {
                    renderBrowser();
                }
            });
        }).start();
    }

    private boolean isStorageRoot(File f) {
        if (f == null) return false;
        for (File root : storageRoots()) {
            if (root.getAbsolutePath().equals(f.getAbsolutePath())) return true;
        }
        return false;
    }

    /** A 1-pixel separator line in the theme's line color. */
    private View hairline(int indentDp) {
        View v = new View(this);
        v.setBackgroundColor(themeColor(R.attr.appLine));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        if (indentDp > 0) lp.setMarginStart(dp(indentDp));
        v.setLayoutParams(lp);
        return v;
    }

    private View browseRow(BrowseEntry e, String subtitle) {
        File f = e.file;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, dp(8));
        boolean selectable = selectMode && !e.dir && isArchiveFile(f)
                && browseMode != BROWSE_PICK_FOLDER;
        TextView tvName = new TextView(this);
        String nameText = e.dir ? f.getName() + " /" : f.getName();
        if (selectable) {
            boolean chosen = selectedPaths.contains(f.getAbsolutePath());
            nameText = (chosen ? "✓  " : "○  ") + nameText;
        }
        tvName.setText(nameText);
        tvName.setTextColor(themeColor(selectable
                && selectedPaths.contains(f.getAbsolutePath())
                ? R.attr.appAccent : R.attr.appInk));
        tvName.setTextSize(15);
        box.addView(tvName);
        TextView tvDetail = new TextView(this);
        String date = new SimpleDateFormat("MMM d, yyyy", Locale.US)
                .format(new Date(e.modified));
        tvDetail.setText(e.dir
                ? "Folder • " + date
                : Friendly.formatBytes(e.length) + " • " + date);
        tvDetail.setTextColor(themeColor(R.attr.appInkSoft));
        tvDetail.setTextSize(13);
        box.addView(tvDetail);
        if (browseMode == BROWSE_BIGGEST && !e.dir) {
            TextView tvNeed = new TextView(this);
            if (e.neededBytes >= 0) {
                tvNeed.setText("Needs only " + Friendly.formatBytes(e.neededBytes) + " free");
                tvNeed.setTextColor(themeColor(R.attr.appGood));
            } else if (e.neededBytes == -2 && bigScanChecking) {
                tvNeed.setText("Checking…");
                tvNeed.setTextColor(themeColor(R.attr.appInkSoft));
            }
            if (tvNeed.getText().length() > 0) {
                tvNeed.setTextSize(13);
                box.addView(tvNeed);
            }
        }
        if (subtitle != null) {
            TextView tvSub = new TextView(this);
            tvSub.setText(subtitle);
            tvSub.setTextColor(themeColor(R.attr.appInkSoft));
            tvSub.setTextSize(12);
            box.addView(tvSub);
        }
        PressFx.attach(box);
        box.setOnClickListener(v -> onBrowseRowClicked(f));
        return box;
    }

    private void onBrowseRowClicked(File f) {
        if (f.isDirectory()) {
            browseDir = f;
            etSearch.setText("");
            tvBrowseStatus.setVisibility(View.GONE);
            renderBrowser();
            return;
        }
        if (browseMode == BROWSE_PICK_FOLDER) {
            Toast.makeText(this, "Open a folder, then tap Use This Folder.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (!isArchiveFile(f)) {
            Toast.makeText(this, "Please choose a ZIP, 7z or RAR file.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (selectMode && browseMode != BROWSE_PICK_FOLDER) {
            String path = f.getAbsolutePath();
            if (selectedPaths.contains(path)) selectedPaths.remove(path);
            else selectedPaths.add(path);
            renderBrowser();
            return;
        }
        pickZipFile(f);
    }

    /** Builds the queue from the browser's multi-select and goes
     *  to the confirm screen. */
    private void useSelectedFiles() {
        if (selectedPaths.isEmpty()) return;
        List<QueuePick> picks = new ArrayList<>();
        List<String> paths = new ArrayList<>(selectedPaths);
        Collections.sort(paths);
        for (String p : paths) {
            File f = new File(p);
            if (!f.isFile()) continue;
            QueuePick qp = new QueuePick();
            qp.file = f;
            qp.name = f.getName();
            qp.size = f.length();
            picks.add(qp);
        }
        selectedPaths.clear();
        selectMode = false;
        btnSelectMode.setText("Select several files");
        if (picks.isEmpty()) return;
        if (picks.size() == 1) {
            pickZipFile(picks.get(0).file);
            return;
        }
        pickedUri = null;
        pickedFile = null;
        pickedEntries = null;
        queuePicks = picks;
        browseGen++;
        setTab(TAB_HOME);
        parseQueuePicks();
    }

    /** Default destination folder for one named archive:
     *  Downloads / Hatch by CJVFX / <name without extension>. */
    private File defaultDestDirFor(String archiveName) {
        File downloads = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        return new File(new File(downloads, DEFAULT_FOLDER), baseNameOf(archiveName));
    }

    private String baseNameOf(String archiveName) {
        String base = archiveName != null ? archiveName : "files";
        String lower = base.toLowerCase(Locale.US);
        for (String ext : new String[]{".zip", ".7z", ".rar"}) {
            if (lower.endsWith(ext)) {
                base = base.substring(0, base.length() - ext.length());
                break;
            }
        }
        base = base.replaceAll("[^a-zA-Z0-9._-]", "_");
        return base.isEmpty() ? "files" : base;
    }

    /** Recursive walk collecting matching files. Stops early when the
     *  budget runs out so a huge phone can never hang the browser. */
    private void walkFiles(File dir, String queryLower, boolean zipsOnly,
                           List<File> out, int[] budget, int resultCap) {
        if (budget[0]-- <= 0 || out.size() >= resultCap) return;
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Exception e) {
            return;
        }
        if (children == null) return;
        for (File c : children) {
            if (budget[0] <= 0 || out.size() >= resultCap) return;
            String name = c.getName();
            if (name.startsWith(".")) continue;
            if (c.isDirectory()) {
                walkFiles(c, queryLower, zipsOnly, out, budget, resultCap);
            } else if (c.isFile()) {
                if (zipsOnly && !isArchiveFile(c)) continue;
                if (queryLower == null
                        || name.toLowerCase(Locale.US).contains(queryLower)) {
                    out.add(c);
                }
            }
        }
    }

    private void startSearch(String query) {
        final int gen = ++browseGen;
        final File from = browseDir;
        final boolean zipOnly = switchZipOnly.isChecked();
        tvBrowseStatus.setText("Looking for \"" + query + "\"…");
        tvBrowseStatus.setVisibility(View.VISIBLE);
        new Thread(() -> {
            List<File> found = new ArrayList<>();
            if (from != null) {
                walkFiles(from, query.toLowerCase(Locale.US), zipOnly,
                        found, new int[]{60000}, 300);
            }
            // Capture sizes/dates here, on the background thread,
            // so the rows below cost the UI thread nothing.
            List<BrowseEntry> entries = new ArrayList<>();
            for (File f : found) entries.add(new BrowseEntry(f));
            sortEntries(entries, prefs().getInt(PREF_BROWSE_SORT, 2));
            runOnUiThread(() -> {
                if (gen != browseGen || currentTab != TAB_FILES) return;
                listBrowse.removeAllViews();
                boolean firstRow = true;
                for (BrowseEntry e : entries) {
                    if (!firstRow) listBrowse.addView(hairline(0));
                    firstRow = false;
                    listBrowse.addView(browseRow(e, friendlyPath(e.file.getParentFile())));
                }
                tvBrowseStatus.setText(entries.isEmpty()
                        ? "Nothing found with that name. Try a shorter "
                                + "name, or choose a ZIP from anywhere "
                                + "on your phone."
                        : entries.size() + " found");
                tvBrowseStatus.setVisibility(View.VISIBLE);
                if (entries.isEmpty()) {
                    listBrowse.addView(emptyStateButton(Friendly.CHOOSE_ZIP,
                            this::chooseZipFromEmptyState));
                }
            });
        }).start();
    }

    private void startBigScan() {
        final int gen = ++browseGen;
        bigZipResults.clear();
        tvBrowseStatus.setText("Looking for ZIP files on your phone…");
        tvBrowseStatus.setVisibility(View.VISIBLE);
        new Thread(() -> {
            List<File> found = new ArrayList<>();
            int[] budget = new int[]{120000};
            for (File root : storageRoots()) {
                walkFiles(root, null, true, found, budget, 2000);
                if (budget[0] <= 0) break;
            }
            // Sizes captured here, on the background thread; the
            // sort and the rows then cost the UI thread nothing.
            List<BrowseEntry> entries = new ArrayList<>();
            for (File f : found) entries.add(new BrowseEntry(f));
            entries.sort(Comparator.comparingLong((BrowseEntry e) -> e.length).reversed());
            runOnUiThread(() -> {
                if (gen != browseGen || currentTab != TAB_FILES) return;
                bigZipResults.clear();
                bigZipResults.addAll(entries);
                tvBrowseStatus.setVisibility(View.GONE);
                renderBrowser();
                computeBigScanNeeds(gen);
            });
        }).start();
    }

    /** Second pass of the big-ZIP scan: for each ZIP found, read
     *  its table of contents (on this background thread) and note
     *  the largest single file inside — that is the smallest free
     *  space Hatch needs to open it. Rows update as results land,
     *  throttled so the list never churns. */
    private void computeBigScanNeeds(final int gen) {
        bigScanChecking = true;
        new Thread(() -> {
            long lastRender = 0;
            for (BrowseEntry e : new ArrayList<>(bigZipResults)) {
                if (gen != browseGen) return;
                if (e.neededBytes != -2) continue;
                long needed = -1;
                try {
                    RafArchiveFile raf = new RafArchiveFile(e.file);
                    try {
                        ParseOutcome po = parseArchive(raf, e.file.getName());
                        if (po.entries != null) {
                            // ZIPs shrink as they open, so only the
                            // largest file must fit. 7z / RAR files
                            // open the normal way and need room for
                            // everything inside.
                            needed = "zip".equals(po.format)
                                    ? SpaceExtractor.largestUncompressed(po.entries)
                                    : SpaceExtractor.totalUncompressed(po.entries);
                        }
                    } finally {
                        try { raf.close(); } catch (Exception ignored) { }
                    }
                } catch (Exception ignored) {
                    needed = -1;
                }
                e.neededBytes = needed;
                long now = System.currentTimeMillis();
                if (now - lastRender > 400) {
                    lastRender = now;
                    runOnUiThread(() -> {
                        if (gen == browseGen && currentTab == TAB_FILES
                                && browseMode == BROWSE_BIGGEST) {
                            renderBrowser();
                        }
                    });
                }
            }
            bigScanChecking = false;
            runOnUiThread(() -> {
                if (gen == browseGen && currentTab == TAB_FILES
                        && browseMode == BROWSE_BIGGEST) {
                    renderBrowser();
                }
            });
        }).start();
    }

    private void pickZipFile(File f) {
        PasswordVault.clear();
        pickedFile = f;
        pickedUri = null;
        queuePicks = null;
        pickedName = f.getName();
        pickedSize = f.length();
        pickedEntries = null;
        pickError = null;
        pickedFormat = "zip";
        pickedReadOnly = false;
        pickedListing = null;
        pickedProblem = null;
        if (!destDirCustomized) destDirFile = defaultDestDir();
        browseGen++;
        setTab(TAB_HOME);
        parsePickedPath(f);
    }

    /** Reads the browser-picked file's list in the background. */
    private void parsePickedPath(final File f) {
        final int token = ++parseToken;
        new Thread(() -> {
            ParseOutcome po;
            try {
                RafArchiveFile raf = new RafArchiveFile(f);
                try {
                    po = parseArchive(raf, f.getName());
                } finally {
                    try { raf.close(); } catch (Exception ignored) { }
                }
            } catch (Exception e) {
                po = new ParseOutcome();
                po.error = "open failed";
            }
            if (po.error != null) {
                po.error = "This file does not look like a ZIP, 7z or RAR file, or it "
                        + "cannot be read. Please pick another archive file.";
            }
            final ParseOutcome fPo = po;
            runOnUiThread(() -> {
                if (token != parseToken) return;
                pickedFormat = fPo.format;
                pickedEntries = fPo.entries;
                pickedListing = fPo.listing;
                pickedProblem = fPo.problem;
                pickError = fPo.error;
                refreshUi();
            });
        }).start();
    }

    /** Parses every queue pick in the background, one by one, so
     *  the confirm screen can total up the space they need. */
    private void parseQueuePicks() {
        final int token = ++queueParseToken;
        final List<QueuePick> picks = queuePicks;
        if (picks == null) return;
        new Thread(() -> {
            for (QueuePick qp : picks) {
                ParseOutcome po;
                try {
                    ArchiveFile raf;
                    if (qp.file != null) {
                        raf = new RafArchiveFile(qp.file);
                    } else {
                        ParcelFileDescriptor pfd = getContentResolver()
                                .openFileDescriptor(qp.uri, "r");
                        if (pfd == null) throw new Exception("open failed");
                        raf = new SafArchiveFile(pfd);
                    }
                    try {
                        po = parseArchive(raf, qp.name);
                    } finally {
                        try { raf.close(); } catch (Exception ignored) { }
                    }
                } catch (Exception e) {
                    po = new ParseOutcome();
                    po.error = "open failed";
                }
                qp.format = po.format;
                qp.entries = po.entries;
                if (qp.uri != null && "zip".equals(po.format)) {
                    try {
                        ParcelFileDescriptor probe = getContentResolver()
                                .openFileDescriptor(qp.uri, "rw");
                        if (probe != null) probe.close();
                        else qp.readOnly = true;
                    } catch (Exception e) {
                        qp.readOnly = true;
                    }
                }
                qp.problem = po.problem != null ? po.problem : po.error;
                qp.parsed = true;
                runOnUiThread(() -> {
                    if (token == queueParseToken) refreshUi();
                });
            }
        }).start();
    }

    // ------------------------------------------------------------------
    // Destination folder
    // ------------------------------------------------------------------

    private void launchTreePicker(boolean forAutoStart) {
        pendingAutoStart = forAutoStart;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            Uri initial = destTreeUri != null ? destTreeUri
                    : DocumentsContract.buildTreeDocumentUri(
                            "com.android.externalstorage.documents", "primary:Download");
            i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial);
        } catch (Exception ignored) {
        }
        startActivityForResult(i, REQ_TREE);
    }

    private String lookupTreeName(Uri treeUri) {
        try {
            SafTree tree = new SafTree(getContentResolver(), treeUri);
            String name = tree.displayName(tree.rootDocumentId());
            if (name != null && !name.isEmpty()) return name;
        } catch (Exception ignored) {
        }
        return "Chosen folder";
    }

    private String zipBase() {
        return baseNameOf(pickedName);
    }

    private boolean destIsDownloads() {
        if (destTreeUri == null) return true;
        String vol = null;
        try {
            vol = DocumentsContract.getTreeDocumentId(destTreeUri);
        } catch (Exception ignored) {
        }
        return "primary:Download".equals(vol);
    }

    private String destDisplay() {
        if (destIsDownloads()) {
            return "Downloads / " + DEFAULT_FOLDER + " / " + zipBase();
        }
        return (destTreeName != null ? destTreeName : "Chosen folder") + " / " + zipBase();
    }

    private String[] destSegments() {
        if (destIsDownloads()) {
            return new String[]{DEFAULT_FOLDER, zipBase()};
        }
        return new String[]{zipBase()};
    }

    // ------------------------------------------------------------------
    // Game folder destination (root / Shizuku / direct folders)
    // ------------------------------------------------------------------

    private void onGameDestClicked() {
        if (ExtractionState.get().status == ExtractionState.Status.RUNNING) return;
        gameFlowOpen = true;
        gameListFromAccess = false;
        String mode = PrivAccess.mode(this);
        if (PrivAccess.MODE_ROOT.equals(mode) || PrivAccess.MODE_SHIZUKU.equals(mode)
                || "path".equals(mode)) {
            gameListOpen = true;
            loadGames(false);
        } else {
            gameListOpen = false;
            refreshAccessStatuses();
            probeAccessAsync();
        }
        refreshUi();
    }

    private void closeGameFlow() {
        gameFlowOpen = false;
        gameListOpen = false;
        gameListFromAccess = false;
        refreshUi();
    }

    /** Opens the game list with the access mode already chosen. */
    private void openGameList() {
        gameFlowOpen = true;
        gameListOpen = true;
        gameListFromAccess = true;
        loadGames(false);
        refreshUi();
    }

    private String shizukuStatusText(PrivAccess.ShizukuState state) {
        switch (state) {
            case READY: return "Ready — tap to use Shizuku";
            case NEEDS_PERMISSION: return "Tap, then tap Allow on the question";
            case NOT_RUNNING: return "Installed, but not started yet — tap for the guide";
            case NOT_INSTALLED:
            default: return "Not installed — tap for the guide";
        }
    }

    /** Paints the three access rows from the cached statuses
     *  (instant, no probes on the UI thread). */
    private void refreshAccessStatuses() {
        Boolean root = PrivAccess.peekRoot();
        tvAccessRootStatus.setText(root == null ? "Tap to check"
                : root ? "Ready — tap to use root"
                        : "No root found on this phone — tap for the guide");
        PrivAccess.ShizukuState ss = PrivAccess.peekShizuku();
        tvAccessShizukuStatus.setText(ss == null ? "Tap to check"
                : shizukuStatusText(ss));
        tvAccessPathStatus.setText(fileAccess()
                ? "Ready — tap to look for games"
                : "Needs All Files Access — tap to allow it");
    }

    /** Refreshes the root / Shizuku caches in the background and
     *  repaints the access rows when they land. */
    private void probeAccessAsync() {
        new Thread(() -> {
            PrivAccess.probeRoot();
            PrivAccess.shizukuState(this);
            runOnUiThread(() -> {
                if (gameFlowOpen && !gameListOpen) refreshAccessStatuses();
            });
        }).start();
    }

    private void onPickRoot() {
        Boolean root = PrivAccess.peekRoot();
        if (root == null) {
            tvAccessRootStatus.setText("Checking…");
            new Thread(() -> {
                PrivAccess.probeRoot();
                runOnUiThread(this::onPickRoot);
            }).start();
            return;
        }
        if (root) {
            PrivAccess.setMode(this, PrivAccess.MODE_ROOT);
            Toast.makeText(this, "Root is ready.", Toast.LENGTH_SHORT).show();
            gameListOpen = true;
            gameListFromAccess = true;
            loadGames(false);
            refreshUi();
        } else {
            showTutorial(false, "No root was found on this phone. "
                    + "If your phone is rooted, tap Root again and tap Allow "
                    + "on the question your root app shows.");
        }
    }

    private void onPickShizuku() {
        PrivAccess.ShizukuState state = PrivAccess.shizukuState(this);
        switch (state) {
            case READY:
                PrivAccess.setMode(this, PrivAccess.MODE_SHIZUKU);
                Toast.makeText(this, "Shizuku is ready.", Toast.LENGTH_SHORT).show();
                gameListOpen = true;
                gameListFromAccess = true;
                loadGames(false);
                refreshUi();
                break;
            case NEEDS_PERMISSION:
                pendingShizukuPick = true;
                try {
                    rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU_PERM);
                } catch (Exception e) {
                    pendingShizukuPick = false;
                    showTutorial(true, "Shizuku could not be asked. Open the "
                            + "Shizuku app, make sure it is running, then try again.");
                }
                break;
            case NOT_RUNNING:
                showTutorial(true, "Shizuku is installed, but it is not running "
                        + "yet. Follow the steps below to start it, then come back "
                        + "and tap Shizuku again.");
                break;
            case NOT_INSTALLED:
            default:
                showTutorial(true, "The Shizuku app is not installed yet. "
                        + "Follow the steps below — the first one opens its "
                        + "Play Store page.");
                break;
        }
    }

    private void onPickPathAccess() {
        if (!fileAccess()) {
            Toast.makeText(this, "Allow All Files Access, then tap this again.",
                    Toast.LENGTH_LONG).show();
            requestFileAccess();
            return;
        }
        PrivAccess.setMode(this, "path");
        gameListOpen = true;
        gameListFromAccess = true;
        loadGames(false);
        refreshUi();
    }

    private void showTutorial(boolean shizuku, String note) {
        hideTutorialViews();
        TextView noteView = shizuku ? tvShizukuTutorialNote : tvRootTutorialNote;
        if (note != null && !note.isEmpty()) {
            noteView.setText(note);
            noteView.setVisibility(View.VISIBLE);
        } else {
            noteView.setVisibility(View.GONE);
        }
        (shizuku ? sectionTutorialShizuku : sectionTutorialRoot)
                .setVisibility(View.VISIBLE);
        scrollContent.setVisibility(View.GONE);
        findViewById(R.id.tabBar).setVisibility(View.GONE);
        jobBar.setVisibility(View.GONE);
    }

    private void hideTutorialViews() {
        sectionTutorialShizuku.setVisibility(View.GONE);
        sectionTutorialRoot.setVisibility(View.GONE);
    }

    private void hideTutorials() {
        hideTutorialViews();
        scrollContent.setVisibility(View.VISIBLE);
        findViewById(R.id.tabBar).setVisibility(View.VISIBLE);
        refreshUi();
    }

    private void openShizukuApp() {
        try {
            Intent launch = getPackageManager()
                    .getLaunchIntentForPackage(PrivAccess.SHIZUKU_PACKAGE);
            if (launch != null) {
                startActivity(launch);
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=" + PrivAccess.SHIZUKU_PACKAGE)));
            return;
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://play.google.com/store/apps/details?id="
                            + PrivAccess.SHIZUKU_PACKAGE)));
        } catch (Exception ignored) {
            Toast.makeText(this, "Search for Shizuku on the Play Store.",
                    Toast.LENGTH_LONG).show();
        }
    }

    /** Loads the game list in the background (folders through the
     *  active backend, names/icons/sizes alongside), cached by
     *  access mode so re-opening the list is instant. */
    private void loadGames(boolean force) {
        String mode = PrivAccess.mode(this);
        final String kind = mode.isEmpty() ? "path" : mode;
        final String sig = kind + "|"
                + PrivAccess.storageRoot().getAbsolutePath();
        if (!force && sig.equals(gameRowsSig) && gameRows != null) {
            renderGames();
            return;
        }
        if (gamesLoading) return;
        gamesLoading = true;
        listGames.removeAllViews();
        TextView loading = new TextView(this);
        loading.setText("Looking for games…");
        loading.setTextColor(themeColor(R.attr.appInkSoft));
        loading.setTextSize(14);
        loading.setPadding(0, dp(8), 0, dp(8));
        listGames.addView(loading);
        new Thread(() -> {
            List<GameRow> rows = new ArrayList<>();
            try {
                PrivBackend backend = PrivAccess.backendFor(this, kind);
                if (backend != null) {
                    String root = PrivAccess.storageRoot().getAbsolutePath();
                    List<GameFolders.GameRef> refs = GameFolders.gather(backend, root);
                    PackageManager pm = getPackageManager();
                    for (GameFolders.GameRef ref : refs) {
                        GameRow row = new GameRow();
                        row.ref = ref;
                        row.appName = ref.pkg;
                        try {
                            ApplicationInfo ai = pm.getApplicationInfo(ref.pkg, 0);
                            if ((ai.flags & (ApplicationInfo.FLAG_SYSTEM
                                    | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) {
                                continue; // system apps are not games
                            }
                            CharSequence label = pm.getApplicationLabel(ai);
                            if (label != null) row.appName = label.toString();
                            row.icon = pm.getApplicationIcon(ai);
                        } catch (Exception ignored) {
                        }
                        if (ref.hasObb) {
                            try {
                                row.obbSize = GameFolders.folderSize(backend, ref.obbPath);
                            } catch (Exception ignored) {
                                row.obbSize = -1;
                            }
                        }
                        if (ref.hasData) {
                            try {
                                row.dataSize = GameFolders.folderSize(backend, ref.dataPath);
                            } catch (Exception ignored) {
                                row.dataSize = -1;
                            }
                        }
                        rows.add(row);
                    }
                }
            } catch (Exception ignored) {
            }
            rows.sort(Comparator.comparingLong(
                    (GameRow r) -> Math.max(0, r.obbSize) + Math.max(0, r.dataSize))
                    .reversed());
            final List<GameRow> fRows = rows;
            runOnUiThread(() -> {
                gamesLoading = false;
                gameRows = fRows;
                gameRowsSig = sig;
                if (gameListOpen) renderGames();
            });
        }).start();
    }

    private void renderGames() {
        listGames.removeAllViews();
        if (gameRows == null) return;
        String q = etGamesSearch.getText().toString().trim().toLowerCase(Locale.US);
        int shown = 0;
        boolean first = true;
        for (GameRow row : gameRows) {
            if (!q.isEmpty() && !row.appName.toLowerCase(Locale.US).contains(q)
                    && !row.ref.pkg.toLowerCase(Locale.US).contains(q)) {
                continue;
            }
            if (!first) listGames.addView(hairline(0));
            first = false;
            listGames.addView(gameRowView(row));
            if (row.ref.hasObb && row.ref.hasData
                    && row.ref.pkg.equals(expandedGamePkg)) {
                listGames.addView(gameChoiceRow("Into its OBB folder", row.obbSize,
                        () -> onGameFolderChosen(row, true)));
                listGames.addView(gameChoiceRow("Into its Data folder", row.dataSize,
                        () -> onGameFolderChosen(row, false)));
            }
            shown++;
        }
        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(gameRows.isEmpty()
                    ? "No games with data files were found. If a game is missing, "
                            + "the way in may not be working — go Back and try another one."
                    : "No games match that name.");
            empty.setTextColor(themeColor(R.attr.appInkSoft));
            empty.setTextSize(14);
            empty.setPadding(0, dp(8), 0, dp(8));
            listGames.addView(empty);
            listGames.addView(emptyStateButton(
                    "Save to a normal folder instead", this::closeGameFlow));
        }
    }

    private View gameRowView(GameRow row) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(0, dp(7), 0, dp(7));
        ImageView icon = new ImageView(this);
        int iconSize = dp(42);
        icon.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
        if (row.icon != null) {
            icon.setImageDrawable(row.icon);
        } else {
            icon.setImageResource(R.drawable.ic_tab_files);
            icon.setColorFilter(themeColor(R.attr.appInkSoft));
        }
        box.addView(icon);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginStart(dp(12));
        texts.setLayoutParams(tp);
        TextView tvName = new TextView(this);
        tvName.setText(row.appName);
        tvName.setTextColor(themeColor(R.attr.appInk));
        tvName.setTextSize(16);
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(tvName);
        TextView tvPkg = new TextView(this);
        tvPkg.setText(row.ref.pkg);
        tvPkg.setTextColor(themeColor(R.attr.appInkSoft));
        tvPkg.setTextSize(12);
        tvPkg.setSingleLine(true);
        tvPkg.setEllipsize(TextUtils.TruncateAt.START);
        texts.addView(tvPkg);
        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        ((LinearLayout.LayoutParams) badges.getLayoutParams()).topMargin = dp(4);
        if (row.ref.hasObb) badges.addView(badge("OBB"
                + (row.obbSize >= 0 ? " · " + Friendly.formatBytes(row.obbSize) : "")));
        if (row.ref.hasData) badges.addView(badge("Data"
                + (row.dataSize >= 0 ? " · " + Friendly.formatBytes(row.dataSize) : "")));
        texts.addView(badges);
        box.addView(texts);
        if (row.ref.hasObb && row.ref.hasData) {
            ImageView chevron = new ImageView(this);
            chevron.setImageResource(R.drawable.ic_chevron);
            chevron.setColorFilter(themeColor(R.attr.appInkSoft));
            int chev = dp(20);
            chevron.setLayoutParams(new LinearLayout.LayoutParams(chev, chev));
            chevron.setRotation(row.ref.pkg.equals(expandedGamePkg) ? 90 : 0);
            box.addView(chevron);
        }
        PressFx.attach(box);
        box.setOnClickListener(v -> {
            if (row.ref.hasObb && row.ref.hasData) {
                expandedGamePkg = row.ref.pkg.equals(expandedGamePkg)
                        ? null : row.ref.pkg;
                renderGames();
            } else {
                onGameFolderChosen(row, row.ref.hasObb);
            }
        });
        return box;
    }

    private TextView badge(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextColor(themeColor(R.attr.appAccent));
        tv.setBackgroundResource(R.drawable.seg_track);
        tv.setPadding(dp(7), dp(2), dp(7), dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(6));
        tv.setLayoutParams(lp);
        return tv;
    }

    private View gameChoiceRow(String label, long size, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(54), dp(7), 0, dp(7));
        TextView tv = new TextView(this);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tv.setText(label);
        tv.setTextColor(themeColor(R.attr.appAccent));
        tv.setTextSize(15);
        row.addView(tv);
        if (size >= 0) {
            TextView tvSize = new TextView(this);
            tvSize.setText(Friendly.formatBytes(size));
            tvSize.setTextColor(themeColor(R.attr.appInkSoft));
            tvSize.setTextSize(13);
            row.addView(tvSize);
        }
        PressFx.attach(row);
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private void onGameFolderChosen(GameRow row, boolean obb) {
        destKind = "game";
        String mode = PrivAccess.mode(this);
        gameAccessKind = mode.isEmpty() ? "path" : mode;
        gameRootPath = obb ? row.ref.obbPath : row.ref.dataPath;
        gameLabel = row.appName + (obb ? " — OBB folder" : " — Data folder");
        closeGameFlow();
        Toast.makeText(this, "Files will be saved into: " + gameLabel,
                Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------
    // Space check + confirm screen texts
    // ------------------------------------------------------------------

    private void refreshConfirmTexts() {
        if (queuePicks != null) {
            refreshQueueConfirmTexts();
            return;
        }
        if (pickedUri == null && pickedFile == null) return;
        boolean simple = !"zip".equals(pickedFormat);
        sectionQueueList.setVisibility(View.GONE);
        sectionInsideHead.setVisibility(View.VISIBLE);
        tvPickedName.setText(pickedName);
        tvPickedSize.setText(pickedSize >= 0
                ? "File size: " + Friendly.formatBytes(pickedSize) : "");

        // What is inside: a summary plus files grouped by folder
        // (a big ZIP can hold thousands of files — never one long
        // flat list). The model is rebuilt only for a new pick.
        if (pickedEntries == null) {
            insideGrouped.setData(null, null);
        } else {
            List<EntryGroups.Item> items = new ArrayList<>();
            for (SpaceExtractor.EntryInfo e : pickedEntries) {
                if (e.directory) continue;
                items.add(new EntryGroups.Item(e.name, e.uncompressedSize));
            }
            if (insideGrouped.setData(pickedEntries, items)) {
                etInsideSearch.setText("");
            }
        }
        insideGrouped.render();

        tvDestName.setText(destKindIsGame()
                ? gameLabel : (pickedFile != null ? destDisplayPath() : destDisplay()));
        btnGameDest.setText(destKindIsGame()
                ? "Change the game's folder" : "Save into a game's folder");

        // The Keep choice only exists for ZIP files; 7z and RAR
        // files are always kept (they open the normal way).
        sectionKeepWrap.setVisibility(simple ? View.GONE : View.VISIBLE);
        if (pickedReadOnly && !switchKeep.isChecked()) switchKeep.setChecked(true);
        switchKeep.setEnabled(!pickedReadOnly);
        boolean keep = switchKeep.isChecked() || pickedReadOnly;
        if (simple) {
            tvWarn.setText("This kind of file opens the normal way: the file itself "
                    + "is kept, nothing is shrunk, and the files inside need their "
                    + "full room." + unsupportedNote());
        } else {
            tvWarn.setText((pickedReadOnly
                    ? "This ZIP was shared read-only, so Hatch cannot shrink it. It will be kept exactly as it is and the files inside copied out — that needs room for all the files. "
                    : keep
                    ? "Your ZIP will stay exactly as it is. The files inside will be copied out, and no space will be saved. "
                    : "Please read: while extracting, the ZIP file itself will gradually shrink and disappear to save space. When finished, the ZIP will be gone but all the files inside it will be complete. If you still need the ZIP itself, make a copy first. ")
                    + (SpaceExtractor.anyEncrypted(pickedEntries)
                    ? "This ZIP is password-protected: you will be asked for the password when you start. It is never stored."
                    : ""));
        }

        // Space check / reassurance line.
        spaceOk = false;
        String problem = pickError != null ? pickError : pickedProblem;
        if (problem != null) {
            tvPickError.setText(problem);
            tvPickError.setVisibility(View.VISIBLE);
            tvSpaceLine.setText("");
        } else {
            tvPickError.setVisibility(View.GONE);
            if (pickedEntries == null) {
                tvSpaceLine.setText("Reading the file list…");
                tvSpaceLine.setTextColor(themeColor(R.attr.appInkSoft));
            } else if (simple && pickedListing != null
                    && pickedListing.extractableFiles() == 0) {
                tvPickError.setText("None of the files inside can be opened yet — "
                        + "they use a way of packing that is not supported yet.");
                tvPickError.setVisibility(View.VISIBLE);
                tvSpaceLine.setText("");
            } else {
                computeSpaceLine(keep);
            }
        }
        btnStart.setEnabled(pickedEntries != null && spaceOk);
        btnStart.setText(simple ? "Start" : "I Understand — Start");
    }

    /** A plain note when some files inside a 7z / RAR cannot be
     *  opened yet (they will be skipped and reported). */
    private String unsupportedNote() {
        if (pickedListing == null) return "";
        int skipped = 0;
        String reason = null;
        for (SimpleArchive.SEntry e : pickedListing.entries) {
            if (!e.directory && !e.supported) {
                skipped++;
                if (reason == null) reason = e.unsupportedReason;
            }
        }
        if (skipped == 0) return "";
        return " Note: " + skipped + (skipped == 1 ? " file" : " files")
                + " inside cannot be opened yet and will be skipped. "
                + (reason != null ? reason : "");
    }

    private boolean destKindIsGame() {
        return "game".equals(destKind) && gameRootPath != null;
    }

    /** The confirm screen in queue mode: the chosen files listed,
     *  one folder and one Keep choice for all of them. */
    private void refreshQueueConfirmTexts() {
        sectionQueueList.setVisibility(View.VISIBLE);
        sectionInsideHead.setVisibility(View.GONE);
        insideGrouped.setData(null, null);
        long totalSize = 0;
        boolean allParsed = true;
        boolean anySimple = false;
        listQueue.removeAllViews();
        for (QueuePick qp : queuePicks) {
            if (qp.size > 0) totalSize += qp.size;
            if (!qp.parsed) allParsed = false;
            if (!"zip".equals(qp.format)) anySimple = true;
            TextView row = new TextView(this);
            row.setText(qp.name + (qp.size >= 0
                    ? " — " + Friendly.formatBytes(qp.size) : ""));
            row.setTextColor(themeColor(R.attr.appInk));
            row.setTextSize(15);
            row.setPadding(0, dp(3), 0, dp(3));
            listQueue.addView(row);
        }
        tvPickedName.setText(queuePicks.size() + " files chosen");
        tvPickedSize.setText(totalSize > 0
                ? "Total size: " + Friendly.formatBytes(totalSize) : "");
        tvDestName.setText(destKindIsGame()
                ? gameLabel
                : (queuePicks.get(0).file != null
                        ? queueDestDisplayPath() : destDisplay()));
        btnGameDest.setText(destKindIsGame()
                ? "Change the game's folder" : "Save into a game's folder");
        sectionKeepWrap.setVisibility(View.VISIBLE);
        queueReadOnly = false;
        for (QueuePick qp : queuePicks) if (qp.readOnly) queueReadOnly = true;
        if (queueReadOnly && !switchKeep.isChecked()) switchKeep.setChecked(true);
        switchKeep.setEnabled(!queueReadOnly);
        boolean keep = switchKeep.isChecked() || queueReadOnly;
        tvWarn.setText("The files open one after another. If one of them is damaged, "
                + "it stops and the rest still open."
                + (queueReadOnly
                        ? " At least one file was shared read-only, so all files will be kept, not shrunk."
                        : "")
                + (pickNeedsPassword()
                        ? " A password-protected ZIP is in the list: you will be asked for its password when you start. It is never stored."
                        : "")
                + (anySimple
                        ? " 7z and RAR files in the list open the normal way and are kept."
                        : ""));

        spaceOk = false;
        String problem = null;
        for (QueuePick qp : queuePicks) {
            if (qp.parsed && qp.problem != null) {
                problem = qp.name + ": " + qp.problem;
                break;
            }
        }
        if (problem != null) {
            tvPickError.setText(problem);
            tvPickError.setVisibility(View.VISIBLE);
            tvSpaceLine.setText("");
        } else {
            tvPickError.setVisibility(View.GONE);
            if (!allParsed) {
                tvSpaceLine.setText("Reading the file lists…");
                tvSpaceLine.setTextColor(themeColor(R.attr.appInkSoft));
            } else {
                computeQueueSpaceLine(keep);
            }
        }
        btnStart.setEnabled(allParsed && spaceOk);
        btnStart.setText("Start");
    }

    /** Display path for a queue of browser-picked files. */
    private String queueDestDisplayPath() {
        if (destDirCustomized && destDirFile != null) return friendlyPath(destDirFile);
        return "Downloads / " + DEFAULT_FOLDER + " / (a folder for each file)";
    }

    private void computeSpaceLine(boolean keep) {
        long total = SpaceExtractor.totalUncompressed(pickedEntries);
        long largest = SpaceExtractor.largestUncompressed(pickedEntries);
        boolean simple = !"zip".equals(pickedFormat);

        boolean sameVol;
        long free;
        if (destKindIsGame()) {
            // Game folders live on the primary storage volume;
            // the privileged destination does not change the math.
            File storage = Environment.getExternalStorageDirectory();
            free = SpaceCheck.freeBytesForPath(storage);
            if (pickedFile != null) {
                sameVol = SpaceCheck.sameVolume(pickedFile, storage);
            } else {
                String zipVol = SpaceCheck.volumeIdOfDocument(pickedUri);
                sameVol = "primary".equals(zipVol);
            }
        } else if (pickedFile != null) {
            // Real paths from the built-in browser.
            File dest = destDirFile != null ? destDirFile : defaultDestDir();
            sameVol = SpaceCheck.sameVolume(pickedFile, dest);
            free = SpaceCheck.freeBytesForPath(dest);
        } else {
            String destVol = destTreeUri == null ? "primary"
                    : SpaceCheck.volumeIdOfDocument(destTreeUri);
            String zipVol = SpaceCheck.volumeIdOfDocument(pickedUri);
            sameVol = destVol != null && destVol.equals(zipVol);
            free = SpaceCheck.freeBytesOnVolume(this, destVol);
        }

        long need = (keep || !sameVol || simple) ? total : largest;

        if (free < 0) {
            tvSpaceLine.setText("We could not check the free space in the folder you chose. You can still try.");
            tvSpaceLine.setTextColor(themeColor(R.attr.appInkSoft));
            spaceOk = true;
            return;
        }
        if (free >= need) {
            String msg;
            if (keep || simple) {
                msg = "You need about " + Friendly.formatBytes(need)
                        + " free (all the files). You have "
                        + Friendly.formatBytes(free) + " — you're good.";
            } else if (sameVol) {
                msg = "You only need " + Friendly.formatBytes(need)
                        + " free (your largest file). You have "
                        + Friendly.formatBytes(free) + " — you're good.";
            } else {
                msg = "You need about " + Friendly.formatBytes(need)
                        + " free in the folder you chose. You have "
                        + Friendly.formatBytes(free) + " — you're good.";
            }
            tvSpaceLine.setText(msg);
            tvSpaceLine.setTextColor(themeColor(R.attr.appGood));
            spaceOk = true;
        } else {
            String msg;
            if (!keep && sameVol && !simple) {
                msg = "Not enough free space. Your largest file needs about "
                        + Friendly.formatBytes(need) + " free, but only "
                        + Friendly.formatBytes(free)
                        + " is available. Free up some space, then try again.";
            } else {
                msg = "Not enough space in the folder you chose. It needs about "
                        + Friendly.formatBytes(need) + " free, but only "
                        + Friendly.formatBytes(free)
                        + " is available. Please pick another folder or free up space.";
            }
            tvSpaceLine.setText(msg);
            tvSpaceLine.setTextColor(themeColor(R.attr.appError));
            spaceOk = false;
        }
    }

    /** Space check for a whole queue: the needs of every file in
     *  it, added up against the free space where they will land. */
    private void computeQueueSpaceLine(boolean keep) {
        long needSum = 0;
        long free;
        if (destKindIsGame()) {
            File storage = Environment.getExternalStorageDirectory();
            free = SpaceCheck.freeBytesForPath(storage);
            for (QueuePick qp : queuePicks) {
                long total = SpaceExtractor.totalUncompressed(qp.entries);
                long largest = SpaceExtractor.largestUncompressed(qp.entries);
                boolean sameVol = qp.file != null
                        ? SpaceCheck.sameVolume(qp.file, storage)
                        : "primary".equals(SpaceCheck.volumeIdOfDocument(qp.uri));
                needSum += (keep || !sameVol || !"zip".equals(qp.format))
                        ? total : largest;
            }
        } else if (queuePicks.get(0).file != null) {
            File firstDest = destDirCustomized && destDirFile != null
                    ? destDirFile : defaultDestDirFor(queuePicks.get(0).name);
            free = SpaceCheck.freeBytesForPath(firstDest);
            for (QueuePick qp : queuePicks) {
                long total = SpaceExtractor.totalUncompressed(qp.entries);
                long largest = SpaceExtractor.largestUncompressed(qp.entries);
                File dest = destDirCustomized && destDirFile != null
                        ? destDirFile : defaultDestDirFor(qp.name);
                boolean sameVol = SpaceCheck.sameVolume(qp.file, dest);
                needSum += (keep || !sameVol || !"zip".equals(qp.format))
                        ? total : largest;
            }
        } else {
            String destVol = destTreeUri == null ? "primary"
                    : SpaceCheck.volumeIdOfDocument(destTreeUri);
            free = SpaceCheck.freeBytesOnVolume(this, destVol);
            for (QueuePick qp : queuePicks) {
                long total = SpaceExtractor.totalUncompressed(qp.entries);
                long largest = SpaceExtractor.largestUncompressed(qp.entries);
                String zipVol = SpaceCheck.volumeIdOfDocument(qp.uri);
                boolean sameVol = destVol != null && destVol.equals(zipVol);
                needSum += (keep || !sameVol || !"zip".equals(qp.format))
                        ? total : largest;
            }
        }
        if (free < 0) {
            tvSpaceLine.setText("We could not check the free space in the folder you chose. You can still try.");
            tvSpaceLine.setTextColor(themeColor(R.attr.appInkSoft));
            spaceOk = true;
            return;
        }
        if (free >= needSum) {
            tvSpaceLine.setText("Together they need about "
                    + Friendly.formatBytes(needSum) + " free. You have "
                    + Friendly.formatBytes(free) + " — you're good.");
            tvSpaceLine.setTextColor(themeColor(R.attr.appGood));
            spaceOk = true;
        } else {
            tvSpaceLine.setText("Not enough free space for all of them together. "
                    + "They need about " + Friendly.formatBytes(needSum)
                    + " free, but only " + Friendly.formatBytes(free)
                    + " is available. Free up some space, or pick fewer files.");
            tvSpaceLine.setTextColor(themeColor(R.attr.appError));
            spaceOk = false;
        }
    }

    // ------------------------------------------------------------------
    // Starting / continuing jobs
    // ------------------------------------------------------------------

    private void onStartClicked() {
        if (!spaceOk) return;
        haptic(btnStart);
        if (pickNeedsPassword() && !PasswordVault.has()) {
            promptPassword(null, pw -> verifyPickPassword(pw, this::onStartClicked));
            return;
        }
        boolean needsTree = false;
        if (queuePicks != null) {
            for (QueuePick qp : queuePicks) {
                if (!qp.parsed || qp.entries == null) return;
                if (qp.uri != null) needsTree = true;
            }
        } else {
            if ((pickedUri == null && pickedFile == null) || pickedEntries == null) return;
            needsTree = pickedUri != null;
        }
        if (destKindIsGame()) needsTree = false;
        if (needsTree && destTreeUri == null) {
            // First time: let the user confirm the Downloads folder
            // (the system requires this once), then start right away.
            launchTreePicker(true);
            return;
        }
        askNotificationPermissionThenStart();
    }

    private void askNotificationPermissionThenStart() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            return;
        }
        startJob();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) {
            startJob();
        } else if (requestCode == REQ_STORAGE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                awaitingAccess = false;
                openBrowser(pendingBrowseMode);
            } else {
                awaitingAccess = false;
                setTab(TAB_HOME);
                Toast.makeText(this, "No problem — you can still use " + Friendly.CHOOSE_ZIP + ".",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void startJob() {
        if (queuePicks != null) {
            startQueue();
            return;
        }
        Intent svc = new Intent(this, ExtractionService.class);
        svc.putExtra(ExtractionService.EXTRA_ZIP_NAME, pickedName);
        svc.putExtra(ExtractionService.EXTRA_KEEP_ZIP, switchKeep.isChecked() || pickedReadOnly);
        svc.putExtra(ExtractionService.EXTRA_FORMAT, pickedFormat);
        if (destKindIsGame()) {
            svc.putExtra(ExtractionService.EXTRA_DEST_KIND, "game");
            svc.putExtra(ExtractionService.EXTRA_GAME_ACCESS, gameAccessKind);
            svc.putExtra(ExtractionService.EXTRA_GAME_ROOT, gameRootPath);
            svc.putExtra(ExtractionService.EXTRA_GAME_LABEL, gameLabel);
            svc.putExtra(ExtractionService.EXTRA_DEST_DISPLAY, gameLabel);
            if (pickedFile != null) {
                svc.putExtra(ExtractionService.EXTRA_ZIP_PATH, pickedFile.getAbsolutePath());
            } else {
                if (pickedUri == null) return;
                svc.putExtra(ExtractionService.EXTRA_URI, pickedUri.toString());
            }
        } else if (pickedFile != null) {
            if (destDirFile == null) destDirFile = defaultDestDir();
            svc.putExtra(ExtractionService.EXTRA_ZIP_PATH, pickedFile.getAbsolutePath());
            svc.putExtra(ExtractionService.EXTRA_DEST_PATH, destDirFile.getAbsolutePath());
            svc.putExtra(ExtractionService.EXTRA_DEST_DISPLAY, destDisplayPath());
        } else {
            if (pickedUri == null || destTreeUri == null) return;
            svc.putExtra(ExtractionService.EXTRA_URI, pickedUri.toString());
            svc.putExtra(ExtractionService.EXTRA_DEST_TREE_URI, destTreeUri.toString());
            svc.putExtra(ExtractionService.EXTRA_DEST_SEGMENTS, destSegments());
            svc.putExtra(ExtractionService.EXTRA_DEST_DISPLAY, destDisplay());
        }
        startServiceCompat(svc);
        pickedUri = null;
        pickedFile = null;
        pickedEntries = null;
        refreshUi();
    }

    /** Saves the queue and starts the service on it. One folder
     *  and one Keep choice apply to every file in the queue. */
    private void startQueue() {
        QueueState queue = new QueueState();
        boolean keep = switchKeep.isChecked() || queueReadOnly;
        for (QueuePick qp : queuePicks) {
            QueueState.Spec spec = new QueueState.Spec();
            spec.format = qp.format;
            spec.zipName = qp.name;
            spec.keepZip = keep;
            spec.originalSize = qp.size > 0 ? qp.size
                    : (qp.file != null ? qp.file.length() : 0);
            if (destKindIsGame()) {
                spec.destKind = "game";
                spec.gameAccess = gameAccessKind;
                spec.gameRoot = gameRootPath;
                spec.gameLabel = gameLabel;
                spec.destDisplay = gameLabel;
            } else if (qp.file != null) {
                spec.destPath = destDirCustomized && destDirFile != null
                        ? destDirFile.getAbsolutePath()
                        : defaultDestDirFor(qp.name).getAbsolutePath();
                spec.destDisplay = destDirCustomized && destDirFile != null
                        ? friendlyPath(destDirFile)
                        : "Downloads / " + DEFAULT_FOLDER + " / " + baseNameOf(qp.name);
            } else {
                spec.destTreeUri = destTreeUri != null ? destTreeUri.toString() : null;
                String[] segs = destIsDownloads()
                        ? new String[]{DEFAULT_FOLDER, baseNameOf(qp.name)}
                        : new String[]{baseNameOf(qp.name)};
                for (String s : segs) spec.destSegments.add(s);
                spec.destDisplay = destIsDownloads()
                        ? "Downloads / " + DEFAULT_FOLDER + " / " + baseNameOf(qp.name)
                        : (destTreeName != null ? destTreeName : "Chosen folder")
                                + " / " + baseNameOf(qp.name);
            }
            if (qp.file != null) {
                spec.zipPath = qp.file.getAbsolutePath();
            } else {
                spec.zipUri = qp.uri != null ? qp.uri.toString() : null;
            }
            queue.specs.add(spec);
        }
        queue.total = queue.specs.size();
        queue.save(this);
        Intent svc = new Intent(this, ExtractionService.class);
        svc.putExtra(ExtractionService.EXTRA_QUEUE, true);
        startServiceCompat(svc);
        queuePicks = null;
        refreshUi();
    }

    private void continueJob() {
        JobState saved = resumeIsRescueOffer ? failedJob() : savedJob();
        if (saved != null && SpaceExtractor.anyEncrypted(saved.entries)
                && !PasswordVault.has()) {
            promptPassword("This job is opening a password-protected ZIP. "
                    + "The password was not stored, so please type it again to continue.",
                    pw -> {
                        PasswordVault.set(pw);
                        java.util.Arrays.fill(pw, '\0');
                        continueJob();
                    });
            return;
        }
        Intent svc = new Intent(this, ExtractionService.class);
        if (resumeIsRescueOffer) {
            svc.putExtra(ExtractionService.EXTRA_RESCUE, true);
        } else if (resumeIsQueueOffer) {
            svc.putExtra(ExtractionService.EXTRA_QUEUE, true);
        } else {
            svc.putExtra(ExtractionService.EXTRA_RESUME, true);
        }
        resumeIsRescueOffer = false;
        resumeIsQueueOffer = false;
        startServiceCompat(svc);
        refreshUi();
    }

    private void startRescue() {
        JobState failed = failedJob();
        if (failed != null && SpaceExtractor.anyEncrypted(failed.entries)
                && !PasswordVault.has()) {
            promptPassword("Rescue is opening a password-protected ZIP. "
                    + "The password was not stored, so please type it again.",
                    pw -> {
                        PasswordVault.set(pw);
                        java.util.Arrays.fill(pw, '\0');
                        startRescue();
                    });
            return;
        }
        Intent svc = new Intent(this, ExtractionService.class);
        svc.putExtra(ExtractionService.EXTRA_RESCUE, true);
        startServiceCompat(svc);
        refreshUi();
    }

    private void startServiceCompat(Intent svc) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    private void openFolder() {
        ExtractionState state = ExtractionState.get();
        if (state.destFolderPath != null && !state.destFolderPath.isEmpty()) {
            // Browser job: show the folder in the built-in browser.
            File dir = new File(state.destFolderPath);
            if (dir.isDirectory() && hasFileAccess()) {
                browseMode = BROWSE_NORMAL;
                browseDir = dir;
                setTab(TAB_FILES);
                return;
            }
            Toast.makeText(this, "Look for your files in: " + state.destDisplay,
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (state.destFolderUri != null && !state.destFolderUri.isEmpty()) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(Uri.parse(state.destFolderUri),
                        DocumentsContract.Document.MIME_TYPE_DIR);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        Toast.makeText(this, "Open your Files app and look for: " + state.destDisplay,
                Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------
    // Phone Back button: back inside the app first, exit last.
    // The decision itself is BackNav's (desktop-tested); this
    // snapshots the screen, then carries the decision out.
    // ------------------------------------------------------------------

    /** Android 13+ predictive back: the system gesture/button
     *  calls this instead of onBackPressed when the manifest
     *  opts in (enableOnBackInvokedCallback). Older phones use
     *  onBackPressed below; both land in handleBack(). */
    private void registerPredictiveBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    this::handleBack);
        }
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    /** Remembers a dialog so Back dismisses it (the dialog's own
     *  window normally takes Back first; this covers every
     *  route, including predictive back). */
    private void trackDialog(Dialog dialog) {
        trackDialog(dialog, null);
    }

    /** Same tracking, with the dialog's own cleanup chained
     *  into the dismiss listener instead of replaced by it. */
    void trackDialog(Dialog dialog, Runnable onDismiss) {
        openDialogs.add(dialog);
        dialog.setOnDismissListener(d -> {
            openDialogs.remove(dialog);
            if (onDismiss != null) onDismiss.run();
        });
    }

    private boolean searchTextActive(EditText field) {
        return field != null
                && !field.getText().toString().trim().isEmpty();
    }

    private void handleBack() {
        ExtractionState state = ExtractionState.get();
        boolean hasPick = pickedUri != null || pickedFile != null
                || queuePicks != null;
        BackNav.Snapshot s = new BackNav.Snapshot();
        s.dialogOpen = !openDialogs.isEmpty();
        s.tutorialOpen = sectionTutorialShizuku.getVisibility() == View.VISIBLE
                || sectionTutorialRoot.getVisibility() == View.VISIBLE;
        s.tab = currentTab;
        s.browseVisible = sectionBrowse.getVisibility() == View.VISIBLE;
        s.browseMode = browseMode;
        File parent = browseDir != null ? browseDir.getParentFile() : null;
        s.browseCanUp = parent != null && parent.getParentFile() != null
                && (browseMode == BROWSE_PICK_FOLDER
                        ? !browseDir.equals(browseEntryDir)
                        : !isStorageRoot(browseDir));
        s.selectMode = selectMode;
        s.gameFlowOpen = gameFlowOpen;
        s.gameListOpen = gameListOpen;
        s.gameListFromAccess = gameListFromAccess;
        s.hasPick = hasPick;
        s.status = state.status == ExtractionState.Status.RUNNING
                ? BackNav.STATUS_RUNNING
                : state.status == ExtractionState.Status.DONE
                        || state.status == ExtractionState.Status.FAILED
                        ? BackNav.STATUS_RESULT : BackNav.STATUS_IDLE;
        s.exitArmed = System.currentTimeMillis() - exitArmedAt < 2000;
        // Search and expanded state belong to the top screen.
        if (currentTab == TAB_FILES && s.browseVisible) {
            s.searchActive = searchTextActive(etSearch);
        } else if (currentTab == TAB_HOME && gameFlowOpen && gameListOpen) {
            s.searchActive = searchTextActive(etGamesSearch);
            s.expandedOpen = expandedGamePkg != null;
        } else if (currentTab == TAB_HOME
                && s.status == BackNav.STATUS_RESULT) {
            s.searchActive = searchTextActive(etDoneSearch);
            s.expandedOpen = doneGrouped.hasExpanded();
            s.detailsOpen = tvDetails.getVisibility() == View.VISIBLE;
        } else if (currentTab == TAB_HOME && hasPick) {
            s.searchActive = searchTextActive(etInsideSearch);
            s.expandedOpen = insideGrouped.hasExpanded();
        }

        int action = BackNav.decide(s);
        if (action != BackNav.EXIT_TOAST && action != BackNav.EXIT) {
            exitArmedAt = 0;
        }
        switch (action) {
            case BackNav.DISMISS_DIALOG:
                openDialogs.get(openDialogs.size() - 1).dismiss();
                break;
            case BackNav.HIDE_TUTORIAL:
                hideTutorials();
                break;
            case BackNav.CLEAR_SEARCH:
                if (currentTab == TAB_FILES) etSearch.setText("");
                else if (gameFlowOpen && gameListOpen) {
                    etGamesSearch.setText("");
                } else if (s.status == BackNav.STATUS_RESULT) {
                    etDoneSearch.setText("");
                } else {
                    etInsideSearch.setText("");
                }
                break;
            case BackNav.CANCEL_SELECTION:
                selectMode = false;
                selectedPaths.clear();
                btnSelectMode.setText("Select several files");
                renderBrowser();
                break;
            case BackNav.COLLAPSE_EXPANDED:
                if (gameFlowOpen && gameListOpen) {
                    expandedGamePkg = null;
                    renderGames();
                } else if (s.status == BackNav.STATUS_RESULT) {
                    doneGrouped.collapseAll();
                    tvDetails.setVisibility(View.GONE);
                    btnDetails.setText("See details");
                } else {
                    insideGrouped.collapseAll();
                }
                break;
            case BackNav.BROWSE_EXIT_BIGGEST:
                browseMode = BROWSE_NORMAL;
                refreshUi();
                break;
            case BackNav.BROWSE_UP:
                browseDir = parent;
                etSearch.setText("");
                tvBrowseStatus.setVisibility(View.GONE);
                renderBrowser();
                break;
            case BackNav.BROWSE_TO_HOME:
            case BackNav.TAB_TO_HOME:
                browseGen++;
                setTab(TAB_HOME);
                break;
            case BackNav.GAME_LIST_TO_ACCESS:
                gameListOpen = false;
                gameListFromAccess = false;
                refreshAccessStatuses();
                refreshUi();
                break;
            case BackNav.GAME_FLOW_CLOSE:
                closeGameFlow();
                break;
            case BackNav.RUNNING_CONFIRM_LEAVE:
                // Back never stops, pauses or shrinks anything:
                // the job keeps running in its service either
                // way; leaving only puts Hatch in the background.
                showCardDialog("A job is still running",
                        "Your files are still being opened. If you "
                                + "leave, the job keeps going and "
                                + "Hatch tells you when it is done. "
                                + "Nothing is stopped or deleted.",
                        "Leave Hatch", () -> moveTaskToBack(true),
                        "Stay", null);
                break;
            case BackNav.RESULT_TO_PICK:
                ExtractionState.get().backToIdle();
                pickedUri = null;
                pickedFile = null;
                pickedEntries = null;
                queuePicks = null;
                etDoneSearch.setText("");
                refreshUi();
                break;
            case BackNav.CONFIRM_CLEAR_PICK:
                // Forget the pick only. The ZIP file itself is
                // never opened, shrunk or deleted by Back.
                parseToken++;
                queueParseToken++;
                pickedUri = null;
                pickedFile = null;
                pickedEntries = null;
                pickedListing = null;
                pickedProblem = null;
                pickError = null;
                queuePicks = null;
                etInsideSearch.setText("");
                refreshUi();
                break;
            case BackNav.EXIT_TOAST:
                exitArmedAt = System.currentTimeMillis();
                Toast.makeText(this, "Press Back again to exit Hatch",
                        Toast.LENGTH_SHORT).show();
                break;
            case BackNav.EXIT:
            default:
                finish();
                break;
        }
    }

    // ------------------------------------------------------------------
    // Battery card
    // ------------------------------------------------------------------

    private void refreshBatteryCard() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || prefs().getBoolean(PREF_BATTERY_DISMISSED, false)) {
            batteryCard.setVisibility(View.GONE);
            return;
        }
        if (batteryProbing) return;
        batteryProbing = true;
        // isIgnoringBatteryOptimizations() is a call into the
        // system power service; keep it off the UI thread so
        // starting or returning to the app never waits on it.
        new Thread(() -> {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            boolean show = pm != null
                    && !pm.isIgnoringBatteryOptimizations(getPackageName());
            runOnUiThread(() -> {
                batteryProbing = false;
                batteryCard.setVisibility(show ? View.VISIBLE : View.GONE);
            });
        }).start();
    }

    /** Progress bars glide to their new value instead of jumping —
     *  a small tween on the framework animator, only when the step
     *  is small enough that a glide reads as motion, not lag. */
    private void animateProgress(final android.widget.ProgressBar bar, int to) {
        if (bar == null) return;
        int from = bar.getProgress();
        if (!PressFx.animationsEnabled() || Math.abs(to - from) > 25 || to < from) {
            bar.setProgress(to);
            return;
        }
        android.animation.ObjectAnimator anim = android.animation.ObjectAnimator.ofInt(bar, "progress", from, to);
        anim.setDuration(180);
        anim.setInterpolator(easeOut);
        anim.start();
    }

    // ------------------------------------------------------------------
    // Screen state
    // ------------------------------------------------------------------

    private void setTab(int tab) {
        boolean changed = tab != currentTab;
        if (changed) {
            haptic(tabItems[tab]);
            if (PressFx.animationsEnabled() && tabIcons[tab] != null) {
                tabIcons[tab].setScaleX(0.8f);
                tabIcons[tab].setScaleY(0.8f);
                tabIcons[tab].animate().scaleX(1f).scaleY(1f)
                        .setDuration(220).setInterpolator(easeOut).start();
            }
        }
        currentTab = tab;
        if (tab == TAB_FILES) {
            browseNeedsRender = true;
            if (!fileAccess()) awaitingAccess = true;
        }
        scrollContent.scrollTo(0, 0);
        refreshUi();
        if (changed) animateGroupIn(tabGroup(tab));
    }

    private View tabGroup(int tab) {
        switch (tab) {
            case TAB_FILES: return groupFiles;
            case TAB_HISTORY: return groupHistory;
            case TAB_SETTINGS: return groupSettings;
            default: return groupHome;
        }
    }

    /** Tab content eases in — a soft fade with a small rise, the
     *  iOS way — instead of cutting in instantly. */
    private void animateGroupIn(View group) {
        if (group == null || !PressFx.animationsEnabled()) return;
        group.animate().cancel();
        group.setAlpha(0f);
        group.setTranslationY(dp(8));
        group.animate().alpha(1f).translationY(0f)
                .setDuration(230).setInterpolator(easeOut).start();
    }

    /** One Home section easing in when it first appears. */
    private void easeInSection(View section) {
        if (!PressFx.animationsEnabled()) return;
        section.animate().cancel();
        section.setAlpha(0f);
        section.setTranslationY(dp(10));
        section.animate().alpha(1f).translationY(0f)
                .setDuration(260).setInterpolator(easeOut).start();
    }

    /** Runs the entrance animation for any Home section that just
     *  became visible. Called at the end of refreshUi(); sections
     *  that stay visible (every progress tick) never re-animate. */
    private void animateSectionTransitions() {
        View[] sections = {sectionResume, sectionUpdate, sectionPick, sectionConfirm,
                sectionRunning, sectionResult, sectionGameAccess, sectionGameList};
        for (View s : sections) {
            boolean visible = s.getVisibility() == View.VISIBLE;
            if (visible && !sectionsWereVisible.contains(s)
                    && currentTab == TAB_HOME) {
                easeInSection(s);
            }
            if (visible) sectionsWereVisible.add(s);
            else sectionsWereVisible.remove(s);
        }
    }

    private void refreshTabBar() {
        for (int i = 0; i < tabItems.length; i++) {
            boolean selected = i == currentTab;
            tabItems[i].setBackgroundResource(selected ? R.drawable.tab_pill : 0);
            int color = themeColor(selected ? R.attr.appAccent : R.attr.appInkSoft);
            tabIcons[i].setColorFilter(color);
            tabLabels[i].setTextColor(color);
        }
    }

    /** The floating job bar: the mascot, the current file, progress, and a
     *  Pause/Resume button — shown on every tab while a job is
     *  running or paused, like a music app's mini-player. */
    private void refreshJobBar(ExtractionState state) {
        boolean running = state.status == ExtractionState.Status.RUNNING;
        boolean paused = state.status == ExtractionState.Status.PAUSED;
        JobState saved = null;
        if (!running && !paused && state.status == ExtractionState.Status.IDLE) {
            saved = savedJob();
        }
        boolean show = running || paused || saved != null;
        if (show != jobBarShown) {
            jobBarShown = show;
            final int gen = ++jobBarAnimGen;
            if (show) {
                boolean wasVisible = jobBar.getVisibility() == View.VISIBLE;
                jobBar.setVisibility(View.VISIBLE);
                jobBar.animate().cancel();
                jobBar.animate().setListener(null);
                if (PressFx.animationsEnabled()) {
                    if (!wasVisible) {
                        jobBar.setAlpha(0f);
                        jobBar.setTranslationY(dp(20));
                    }
                    jobBar.animate().alpha(1f).translationY(0f)
                            .setDuration(280).setInterpolator(easeOut).start();
                } else {
                    jobBar.setAlpha(1f);
                    jobBar.setTranslationY(0f);
                }
            } else if (PressFx.animationsEnabled()
                    && jobBar.getVisibility() == View.VISIBLE) {
                // Slide down and fade, then hide. The generation
                // guard keeps a stale end-callback from hiding the
                // bar if it was shown again in the meantime.
                jobBar.animate().cancel();
                jobBar.animate().alpha(0f).translationY(dp(20))
                        .setDuration(200)
                        .setInterpolator(new DecelerateInterpolator())
                        .setListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                if (gen == jobBarAnimGen && !jobBarShown) {
                                    jobBar.setVisibility(View.GONE);
                                    jobBar.setAlpha(1f);
                                    jobBar.setTranslationY(0f);
                                }
                                jobBar.animate().setListener(null);
                            }
                        })
                        .start();
            } else {
                jobBar.setVisibility(View.GONE);
                jobBar.setAlpha(1f);
                jobBar.setTranslationY(0f);
            }
        }
        contentRoot.setPadding(contentRoot.getPaddingLeft(), contentRoot.getPaddingTop(),
                contentRoot.getPaddingRight(), dp(show ? 178 : 112));
        if (!show) return;
        if (running) {
            mascotMini.setMood(MascotView.Mood.WORKING);
            tvJobName.setText(state.currentFile != null && !state.currentFile.isEmpty()
                    ? Friendly.shortName(state.currentFile) : state.zipName);
            String sub = state.percent() + "%";
            if (state.totalFiles > 0) {
                sub += " • File " + state.currentIndex + " of " + state.totalFiles;
            }
            if (state.queueTotal > 1) {
                sub = "File " + state.queueIndex + " of " + state.queueTotal
                        + " — " + Friendly.shortName(state.zipName) + " • " + sub;
            }
            tvJobSub.setText(sub);
            btnJobPause.setText(state.pauseRequested ? "Pausing…" : "Pause");
            btnJobPause.setEnabled(!state.pauseRequested);
        } else {
            mascotMini.setMood(MascotView.Mood.PAUSED);
            if (paused) {
                tvJobName.setText(state.zipName);
                tvJobSub.setText("battery".equals(state.pauseReason)
                        ? "Paused — battery is low (" + state.batteryLevel + "%)"
                        : "Paused — " + state.percent() + "% done");
            } else {
                tvJobName.setText(saved.zipName);
                tvJobSub.setText("Paused — about " + saved.percentDone() + "% done");
            }
            btnJobPause.setText("Resume");
            btnJobPause.setEnabled(true);
        }
    }

    private void renderHistory() {
        long lifetime = prefs().getLong(ExtractionService.PREF_LIFETIME_SAVED, 0);
        String historyJson = prefs().getString(ExtractionService.PREF_HISTORY, "[]");
        // refreshUi() runs on every job state change; rebuilding the
        // list each time would stutter a scroll in progress. The
        // rows only change when the stored history does.
        String key = lifetime + "|" + historyJson;
        if (key.equals(lastHistoryKey)) return;
        lastHistoryKey = key;
        tvHistoryTotal.setText(Friendly.formatBytes(lifetime));
        listHistory.removeAllViews();
        JSONArray history = new JSONArray();
        try {
            history = new JSONArray(historyJson);
        } catch (Exception ignored) {
        }
        if (history.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("No files opened yet. When you open a ZIP, "
                    + "the job and the space it saved will show up here.");
            empty.setTextColor(themeColor(R.attr.appInkSoft));
            empty.setTextSize(14);
            empty.setPadding(0, dp(6), 0, dp(2));
            listHistory.addView(empty);
            listHistory.addView(emptyStateButton(Friendly.CHOOSE_ZIP,
                    this::chooseZipFromEmptyState));
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("MMM d, yyyy", Locale.US);
        for (int i = 0; i < history.length(); i++) {
            JSONObject o = history.optJSONObject(i);
            if (o == null) continue;
            if (i > 0) listHistory.addView(hairline(0));
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(0, dp(8), 0, dp(8));
            TextView tvName = new TextView(this);
            tvName.setText(o.optString("name", "ZIP file"));
            tvName.setTextColor(themeColor(R.attr.appInk));
            tvName.setTextSize(15);
            tvName.setSingleLine(true);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(tvName);
            int files = o.optInt("files", 0);
            boolean ok = o.optBoolean("ok", true);
            String sub = fmt.format(new Date(o.optLong("when", 0)))
                    + " • " + files + (files == 1 ? " file" : " files")
                    + " • " + (ok
                            ? "Saved " + Friendly.formatBytes(o.optLong("saved", 0))
                            : "Stopped — a file was damaged");
            TextView tvSub = new TextView(this);
            tvSub.setText(sub);
            tvSub.setTextColor(themeColor(R.attr.appInkSoft));
            tvSub.setTextSize(13);
            box.addView(tvSub);
            listHistory.addView(box);
        }
    }

    private void refreshUi() {
        // Cheap no-op unless the saved job changed on disk; the
        // reload itself (if any) runs in the background.
        requestSavedJobRefresh();
        requestFailedJobRefresh();
        ExtractionState state = ExtractionState.get();

        groupHome.setVisibility(currentTab == TAB_HOME ? View.VISIBLE : View.GONE);
        groupFiles.setVisibility(currentTab == TAB_FILES ? View.VISIBLE : View.GONE);
        groupHistory.setVisibility(currentTab == TAB_HISTORY ? View.VISIBLE : View.GONE);
        groupSettings.setVisibility(currentTab == TAB_SETTINGS ? View.VISIBLE : View.GONE);

        sectionResume.setVisibility(View.GONE);
        sectionUpdate.setVisibility(View.GONE);
        sectionPick.setVisibility(View.GONE);
        sectionConfirm.setVisibility(View.GONE);
        sectionRunning.setVisibility(View.GONE);
        sectionResult.setVisibility(View.GONE);
        sectionGameAccess.setVisibility(gameFlowOpen && !gameListOpen
                && currentTab == TAB_HOME ? View.VISIBLE : View.GONE);
        sectionGameList.setVisibility(gameFlowOpen && gameListOpen
                && currentTab == TAB_HOME ? View.VISIBLE : View.GONE);
        btnRescue.setVisibility(View.GONE);

        if (currentTab == TAB_FILES) {
            boolean access = fileAccess();
            sectionPermission.setVisibility(access ? View.GONE : View.VISIBLE);
            sectionBrowse.setVisibility(access ? View.VISIBLE : View.GONE);
            if (access && browseNeedsRender) {
                boolean searching = browseMode != BROWSE_BIGGEST
                        && !etSearch.getText().toString().trim().isEmpty();
                if (!searching) {
                    browseNeedsRender = false;
                    renderBrowser();
                }
            }
        }
        if (currentTab == TAB_HISTORY) renderHistory();
        if (currentTab == TAB_SETTINGS) styleAppearanceButtons();

        switch (state.status) {
            case RUNNING: {
                mascot.setMood(MascotView.Mood.WORKING);
                sectionRunning.setVisibility(View.VISIBLE);
                if (state.queueTotal > 1) {
                    tvQueueLine.setText("File " + state.queueIndex + " of "
                            + state.queueTotal + " — " + state.zipName);
                    tvQueueLine.setVisibility(View.VISIBLE);
                } else if (state.rescueMode) {
                    tvQueueLine.setText("Rescue — saving the files that are still good");
                    tvQueueLine.setVisibility(View.VISIBLE);
                } else {
                    tvQueueLine.setVisibility(View.GONE);
                }
                int pct = state.percent();
                tvPercent.setText(pct + "%");
                mascot.setProgress(pct / 100f);
                animateProgress(progressBar, pct);
                if (state.totalFiles > 0 && state.currentFile != null && !state.currentFile.isEmpty()) {
                    tvCurrentFile.setText("Extracting: " + Friendly.shortName(state.currentFile));
                    tvCurrentCount.setText("File " + state.currentIndex + " of " + state.totalFiles
                            + " — this file: " + state.currentFilePercent() + "%");
                } else {
                    tvCurrentFile.setText("Getting ready…");
                    tvCurrentCount.setText("");
                }
                animateProgress(progressFile, state.currentFilePercent());
                tvFreed.setText(state.keepZip
                        ? "Your ZIP is being kept, just as you chose."
                        : "Space saved: " + Friendly.formatBytes(state.freedBytes));
                tvRunDest.setText("Saved to: " + state.destDisplay);
                break;
            }
            case DONE: {
                mascot.setProgress(1f);
                mascot.setMood(MascotView.Mood.DONE);
                sectionResult.setVisibility(View.VISIBLE);
                if (state.queueSummary != null && state.queueTotal > 1) {
                    tvResultTitle.setText("Done! The queue is finished.");
                    tvResultBody.setText(state.queueSummary.trim());
                    tvResultBody.setTextColor(themeColor(R.attr.appInk));
                } else if (state.rescueMode && state.result != null) {
                    int saved = 0;
                    int damaged = 0;
                    for (SpaceExtractor.EntryResult er : state.result.entries) {
                        if (er.ok) saved++;
                        else damaged++;
                    }
                    tvResultTitle.setText("Rescue finished");
                    tvResultBody.setText("Saved " + saved
                            + (saved == 1 ? " file" : " files") + " · " + damaged
                            + (damaged == 1 ? " file was" : " files were")
                            + " too damaged to save.");
                    tvResultBody.setTextColor(themeColor(R.attr.appInk));
                } else if (state.simpleResult != null) {
                    int saved = 0;
                    int skipped = 0;
                    for (SimpleArchive.EntryResult er : state.simpleResult.entries) {
                        if (er.ok) saved++;
                        else skipped++;
                    }
                    tvResultTitle.setText(skipped == 0
                            ? "Done! All your files are ready."
                            : "Done — some files were skipped");
                    tvResultBody.setText("Saved " + saved
                            + (saved == 1 ? " file" : " files")
                            + (skipped > 0
                                    ? " · " + skipped + (skipped == 1
                                            ? " file could" : " files could")
                                            + " not be opened yet (see details)."
                                    : ". Your file was kept, just as it is."));
                    tvResultBody.setTextColor(themeColor(
                            skipped == 0 ? R.attr.appGood : R.attr.appInk));
                } else {
                    tvResultTitle.setText("Done! All your files are ready.");
                    tvResultBody.setText(state.keepZip
                            ? "Your ZIP was kept, just as you chose."
                            : "Space saved: " + Friendly.formatBytes(state.freedBytes));
                    tvResultBody.setTextColor(themeColor(R.attr.appGood));
                }
                tvResultWhere.setText("Saved to: " + state.destDisplay);
                fillDoneList(state);
                fillDetails(state);
                break;
            }
            case FAILED: {
                mascot.setMood(MascotView.Mood.ERROR);
                sectionResult.setVisibility(View.VISIBLE);
                boolean rescueOffer = failedJob() != null;
                if (state.rescueMode) {
                    tvResultTitle.setText("Rescue stopped");
                    tvResultBody.setText(state.errorMessage != null
                            ? state.errorMessage : "Rescue could not finish.");
                    btnRescue.setVisibility(rescueOffer ? View.VISIBLE : View.GONE);
                } else if (rescueOffer) {
                    tvResultTitle.setText("Stopped — a file is damaged");
                    tvResultBody.setText("One file inside the ZIP could not be opened, so we stopped "
                            + "to keep everything safe. Files that were already opened are in the folder. "
                            + "Your ZIP was not fully deleted — the rest of it is still there. "
                            + "Rescue can save the files that are still good: it works on a copy, "
                            + "so your ZIP stays exactly as it is now.");
                    btnRescue.setVisibility(View.VISIBLE);
                } else {
                    tvResultTitle.setText("Stopped");
                    tvResultBody.setText(state.errorMessage != null
                            ? state.errorMessage : "Something stopped the job.");
                }
                tvResultBody.setTextColor(themeColor(R.attr.appInk));
                tvResultWhere.setText(state.destDisplay.isEmpty()
                        ? "" : "Saved to: " + state.destDisplay);
                fillDoneList(state);
                fillDetails(state);
                break;
            }
            case PAUSED:
            case IDLE:
            default: {
                mascot.setMood(state.status == ExtractionState.Status.PAUSED
                        ? MascotView.Mood.PAUSED : MascotView.Mood.IDLE);
                resumeIsRescueOffer = false;
                resumeIsQueueOffer = false;
                // Unfinished job? Offer to continue it.
                JobState saved = savedJob();
                boolean hasPick = pickedUri != null || pickedFile != null
                        || queuePicks != null;
                if (!gameFlowOpen && !hasPick) {
                    if (saved != null) {
                        sectionResume.setVisibility(View.VISIBLE);
                        tvResumeTitle.setText("We found an unfinished job");
                        String body = saved.zipName + " — about " + saved.percentDone()
                                + "% finished (" + saved.doneCount() + " of "
                                + saved.totalFiles() + " files).";
                        if (state.status == ExtractionState.Status.PAUSED
                                && "battery".equals(state.pauseReason)) {
                            body = "Paused — battery is low (" + state.batteryLevel
                                    + "%). Plug in or tap Resume.\n" + body;
                        }
                        tvResumeBody.setText(body);
                        btnContinue.setText("Continue");
                        btnStartOver.setText("Start over");
                        resumeIsQueueOffer = QueueState.exists(this);
                    } else if (failedJob() != null) {
                        // A damaged ZIP from before: offer Rescue.
                        JobState failed = failedJob();
                        sectionResume.setVisibility(View.VISIBLE);
                        tvResumeTitle.setText("A damaged ZIP stopped earlier");
                        tvResumeBody.setText(failed.zipName + " — Rescue works on a "
                                + "copy of the ZIP and saves every file that is still "
                                + "good. The ZIP itself is not changed.");
                        btnContinue.setText("Save the files that are still good");
                        btnStartOver.setText("Forget it");
                        resumeIsRescueOffer = true;
                    } else if (QueueState.exists(this)) {
                        sectionResume.setVisibility(View.VISIBLE);
                        tvResumeTitle.setText("A queue is waiting");
                        tvResumeBody.setText("Some files you chose earlier are still "
                                + "waiting to be opened, one after another.");
                        btnContinue.setText("Continue the queue");
                        btnStartOver.setText("Forget it");
                        resumeIsQueueOffer = true;
                    }
                }
                if (gameFlowOpen) {
                    // The game access / list sections replace the
                    // pick and confirm cards while the flow is open.
                } else if (hasPick) {
                    sectionConfirm.setVisibility(View.VISIBLE);
                    refreshConfirmTexts();
                } else {
                    sectionPick.setVisibility(View.VISIBLE);
                    long lifetime = prefs().getLong(ExtractionService.PREF_LIFETIME_SAVED, 0);
                    tvLifetime.setText(Friendly.formatBytes(lifetime));
                }
                break;
            }
        }

        refreshUpdateCard();

        animateSectionTransitions();
        refreshTabBar();
        refreshJobBar(state);
    }

    // ------------------------------------------------------------------
    // Update found card (see UpdateCheck)
    // ------------------------------------------------------------------

    /** Shows the "Update found" card on Home when the update
     *  check has a newer, not-skipped version stored. Runs at the
     *  end of refreshUi(); reads only stored values, never the
     *  network, so it cannot slow the screen down. */
    private void refreshUpdateCard() {
        UpdateCheck.Info info = currentTab == TAB_HOME && !gameFlowOpen
                ? UpdateCheck.pendingUpdate(this) : null;
        if (info == null) {
            sectionUpdate.setVisibility(View.GONE);
            return;
        }
        sectionUpdate.setVisibility(View.VISIBLE);
        String name = info.versionName == null || info.versionName.isEmpty()
                ? "" : " v" + info.versionName;
        tvUpdateTitle.setText("Update found — Hatch by CJVFX" + name);
        tvUpdateBody.setText(info.whatsNew == null || info.whatsNew.isEmpty()
                ? "A newer version of Hatch by CJVFX is ready."
                : info.whatsNew);
        if (!updateDownloading) {
            btnUpdateInstall.setText(info.downloadUrl == null || info.downloadUrl.isEmpty()
                    ? "Get it from CJ Hub" : "Download and install");
        }
    }

    /**
     * Offers the update popup when it is due (the decision itself
     * is UpdatePopupPolicy's): a pending update whose popup has
     * not been shown yet, with no job running. Called when the
     * app opens, when a check finds something, and whenever the
     * job state changes — so a popup held back by a running job
     * appears as soon as the job ends, and never during one.
     * Anything that owns the screen right now (a tutorial, the
     * game-folder flow, the popup itself, an update download, a
     * manual check in flight) also holds it back; it is simply
     * offered again at the next call.
     */
    private void maybeShowUpdatePopup() {
        if (updatePopupOpen || updateDownloading || updateChecking) return;
        if (isFinishing() || isDestroyed()) return;
        if (gameFlowOpen) return;
        if (sectionTutorialShizuku.getVisibility() == View.VISIBLE
                || sectionTutorialRoot.getVisibility() == View.VISIBLE) return;
        UpdateCheck.Info info = UpdateCheck.pendingUpdate(this);
        boolean running = ExtractionState.get().status
                == ExtractionState.Status.RUNNING;
        if (!UpdatePopupPolicy.due(info == null ? 0 : info.versionCode,
                UpdateCheck.popupShownVersion(this), running)) return;
        showUpdatePopup(info);
    }

    /**
     * The popup itself: an iOS-style rounded card over the dimmed
     * app — the app's name and the new version, the what's-new
     * text, and Update now / Later. The version is marked as
     * shown before the popup appears, so it can never pop twice
     * for the same version, however the app is closed afterwards.
     * "Later" loses nothing: the Home card keeps the update.
     */
    private void showUpdatePopup(final UpdateCheck.Info info) {
        UpdateCheck.markPopupShown(this, info.versionCode);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setElevation(dp(8));
        int pad = dp(22);
        card.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        String name = info.versionName == null || info.versionName.isEmpty()
                ? "" : " v" + info.versionName;
        title.setText("Update found — Hatch by CJVFX" + name);
        title.setTextColor(themeColor(R.attr.appInk));
        title.setTextSize(19);
        title.setTypeface(Typeface.create(title.getTypeface(), Typeface.BOLD));
        card.addView(title);

        TextView body = new TextView(this);
        body.setText(info.whatsNew == null || info.whatsNew.isEmpty()
                ? "A newer version of Hatch by CJVFX is ready."
                : info.whatsNew);
        body.setTextColor(themeColor(R.attr.appInkSoft));
        body.setTextSize(15);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(8);
        card.addView(dialogScroll(body), bodyLp);

        Button btnNow = new Button(this);
        btnNow.setText("Update now");
        btnNow.setBackgroundResource(R.drawable.btn_primary);
        btnNow.setTextColor(themeColor(R.attr.appAccentInk));
        btnNow.setTextSize(18);
        btnNow.setMinHeight(dp(56));
        LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nowLp.topMargin = dp(16);
        card.addView(btnNow, nowLp);

        Button btnLater = new Button(this);
        btnLater.setText("Later");
        btnLater.setBackgroundResource(R.drawable.btn_soft);
        btnLater.setTextColor(themeColor(R.attr.appInk));
        btnLater.setTextSize(16);
        btnLater.setMinHeight(dp(50));
        LinearLayout.LayoutParams laterLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        laterLp.topMargin = dp(10);
        card.addView(btnLater, laterLp);

        FrameLayout root = new FrameLayout(this);
        root.addView(card);

        final Dialog dialog = new Dialog(this);
        setupCardDialog(dialog, root, card);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        setupCardWindow(dialog);
        dialog.setOnDismissListener(d -> {
            updatePopupOpen = false;
            openDialogs.remove(dialog);
            if (updateDialog == dialog) updateDialog = null;
        });
        btnNow.setOnClickListener(v -> {
            dialog.dismiss();
            // The download's progress lives on the Home card, so
            // go there first, then run the usual flow (download,
            // safety check, installer).
            if (currentTab != TAB_HOME) setTab(TAB_HOME);
            onUpdateInstallClicked();
        });
        btnLater.setOnClickListener(v -> dialog.dismiss());
        PressFx.attachToTree(root);

        updateDialog = dialog;
        updatePopupOpen = true;
        openDialogs.add(dialog);
        dialog.show();
        if (PressFx.animationsEnabled()) {
            card.setAlpha(0f);
            card.setScaleX(0.94f);
            card.setScaleY(0.94f);
            card.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(200).setInterpolator(easeOut).start();
        }
    }

    /** Takes the update popup down, if it is up. */
    private void dismissUpdatePopup() {
        if (updateDialog != null) {
            try {
                updateDialog.dismiss();
            } catch (Exception ignored) {
            }
            updateDialog = null;
        }
        updatePopupOpen = false;
    }

    /**
     * Settings → Check for updates: a check the user asked for,
     * so it runs at once (no once-a-day limit) and always
     * answers — the popup when an update is found, a plain line
     * under the button otherwise.
     */
    private void onCheckUpdatesClicked() {
        if (updateChecking) return;
        updateChecking = true;
        btnCheckUpdates.setEnabled(false);
        tvUpdateCheckStatus.setVisibility(View.VISIBLE);
        tvUpdateCheckStatus.setText("Checking…");
        UpdateCheck.checkNow(this, result -> runOnUiThread(() -> {
            updateChecking = false;
            btnCheckUpdates.setEnabled(true);
            refreshUi();
            switch (result) {
                case FOUND: {
                    UpdateCheck.Info info = UpdateCheck.pendingUpdate(this);
                    boolean running = ExtractionState.get().status
                            == ExtractionState.Status.RUNNING;
                    String name = info == null || info.versionName == null
                            || info.versionName.isEmpty()
                            ? "" : " v" + info.versionName;
                    if (info != null && !running && !updatePopupOpen
                            && UpdateCheck.popupShownVersion(this)
                                    != info.versionCode) {
                        // The popup is the answer.
                        tvUpdateCheckStatus.setVisibility(View.GONE);
                        showUpdatePopup(info);
                    } else if (running) {
                        tvUpdateCheckStatus.setText("Update found — Hatch by CJVFX"
                                + name + " is ready. It will pop up when the "
                                + "current job finishes.");
                    } else {
                        // This version's popup was already shown
                        // once; the Home card still offers it.
                        tvUpdateCheckStatus.setText("Hatch by CJVFX" + name
                                + " is ready — the update card is on the "
                                + "Home tab.");
                    }
                    break;
                }
                case LATEST:
                    tvUpdateCheckStatus.setText("You have the latest version.");
                    break;
                case OFFLINE:
                    tvUpdateCheckStatus.setText("You are offline, so the update "
                            + "check could not be made. No problem — everything "
                            + "else in Hatch works offline. Try again when you "
                            + "are online, only if you want the update.");
                    break;
                default:
                    tvUpdateCheckStatus.setText("The update check did not work. "
                            + "Hatch itself still works fully offline — please "
                            + "try the check again later.");
                    break;
            }
        }));
    }

    private void onUpdateInstallClicked() {
        UpdateCheck.Info info = UpdateCheck.pendingUpdate(this);
        if (info == null) {
            refreshUi();
            return;
        }
        if (info.downloadUrl == null || info.downloadUrl.isEmpty()) {
            // No direct link for this update: the Hub carries it.
            Intent hub = getPackageManager()
                    .getLaunchIntentForPackage(UpdateCheck.HUB_PACKAGE);
            if (hub != null) {
                startActivity(hub);
            } else {
                Toast.makeText(this, "Get the update from CJ Hub",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (updateDownloading) return;
        updateDownloading = true;
        btnUpdateInstall.setEnabled(false);
        btnUpdateSkip.setEnabled(false);
        progressUpdate.setVisibility(View.VISIBLE);
        progressUpdate.setIndeterminate(true);
        tvUpdateProgress.setVisibility(View.VISIBLE);
        tvUpdateProgress.setText("Downloading…");
        new Thread(() -> {
            UpdateCheck.DownloadResult result = UpdateCheck.download(this, info, (done, total) ->
                    runOnUiThread(() -> {
                        if (total > 0) {
                            progressUpdate.setIndeterminate(false);
                            int pct = (int) Math.min(100, done * 100 / total);
                            progressUpdate.setProgress(pct);
                            tvUpdateProgress.setText("Downloading… " + pct + "%  ("
                                    + Friendly.formatBytes(done) + " of "
                                    + Friendly.formatBytes(total) + ")");
                        } else {
                            tvUpdateProgress.setText("Downloading… "
                                    + Friendly.formatBytes(done));
                        }
                    }));
            runOnUiThread(() -> {
                updateDownloading = false;
                btnUpdateInstall.setEnabled(true);
                btnUpdateSkip.setEnabled(true);
                progressUpdate.setVisibility(View.GONE);
                if (result.checksumFailed) {
                    // Plainly, on the card itself: the file that
                    // arrived is not the file the catalogue
                    // promised, so it was deleted, not installed.
                    tvUpdateProgress.setVisibility(View.VISIBLE);
                    tvUpdateProgress.setText("The downloaded file did not pass "
                            + "its safety check, so it was not installed. "
                            + "Please try again.");
                } else {
                    tvUpdateProgress.setVisibility(View.GONE);
                    if (result.file != null) {
                        launchApkInstaller(result.file);
                    } else {
                        Toast.makeText(this,
                                "The download did not finish. Check your connection and try again.",
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }, "hatch-update-download").start();
    }

    /** Hands a downloaded update file to the system installer. */
    private void launchApkInstaller(File apk) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this,
                    "Allow Hatch by CJVFX to install apps, then come back and tap Download and install again.",
                    Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
            }
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(ApkProvider.uriFor(this, apk),
                "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "The installer could not be opened.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private View fileRow(String name, long size) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(3), 0, dp(3));
        TextView tvName = new TextView(this);
        tvName.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tvName.setText(name);
        tvName.setTextColor(themeColor(R.attr.appInk));
        tvName.setTextSize(14);
        TextView tvSize = new TextView(this);
        tvSize.setText(Friendly.formatBytes(size));
        tvSize.setTextColor(themeColor(R.attr.appInkSoft));
        tvSize.setTextSize(14);
        tvSize.setGravity(Gravity.END);
        row.addView(tvName);
        row.addView(tvSize);
        return row;
    }

    // ------------------------------------------------------------------
    // Grouped archive file list (summary + folders + search)
    // ------------------------------------------------------------------

    /**
     * Renders an archive's files into a container as: a summary line
     * (how many files, how big in total, the biggest file), then one
     * tappable row per folder. Folders start closed; tapping one
     * shows its files. Typing in the search box switches to a flat
     * list of matching files from every folder.
     *
     * Rendering is capped — how many folder rows, how many files per
     * open folder, how many search hits — so even a 50,000-file
     * archive stays smooth. A "Show all" row lifts a cap only when
     * the user asks for it.
     */
    private class GroupedList {
        private static final int FOLDER_CAP = 300;
        private static final int FILE_CAP = 100;
        private static final int SEARCH_CAP = 300;

        private LinearLayout container;
        private TextView summaryView;
        private TextView biggestView;
        private Object source; // identity of the data the model came from
        private EntryGroups.Model model;
        private final Set<String> expanded = new HashSet<>();
        private final Set<String> showAllFiles = new HashSet<>();
        private boolean showAllFolders;
        private String query = "";
        // Rebuilds happen only when something actually changed, so
        // the frequent refreshUi() calls during a job never churn
        // the list under the user's finger.
        private boolean dirty = true;
        private boolean animating = false;

        void bind(LinearLayout container, TextView summaryView, TextView biggestView) {
            this.container = container;
            this.summaryView = summaryView;
            this.biggestView = biggestView;
        }

        /**
         * Points the list at new data. The grouped model is rebuilt —
         * and the expand/search state reset — only when
         * {@code sourceKey} is a different object than last time.
         *
         * @return true when a new model was built
         */
        boolean setData(Object sourceKey, List<EntryGroups.Item> items) {
            if (items == null) {
                if (model != null || source != null) dirty = true;
                source = null;
                model = null;
                expanded.clear();
                showAllFiles.clear();
                showAllFolders = false;
                query = "";
                return false;
            }
            if (sourceKey == source && model != null) return false;
            source = sourceKey;
            model = EntryGroups.build(items);
            expanded.clear();
            showAllFiles.clear();
            showAllFolders = false;
            query = "";
            dirty = true;
            return true;
        }

        boolean hasExpanded() {
            return !expanded.isEmpty() || !showAllFiles.isEmpty()
                    || showAllFolders;
        }

        void collapseAll() {
            expanded.clear();
            showAllFiles.clear();
            showAllFolders = false;
            dirty = true;
            render();
        }

        void setQuery(String q) {
            String next = q == null ? "" : q.trim();
            if (next.equals(query)) return;
            query = next;
            dirty = true;
            render();
        }

        void render() {
            if (container == null || !dirty) return;
            dirty = false;
            container.removeAllViews();
            if (model == null || model.fileCount == 0) {
                summaryView.setText("");
                biggestView.setText("");
                return;
            }
            summaryView.setText(counted(model.fileCount, "file", "files") + " — "
                    + Friendly.formatBytes(model.totalSize) + " in total");
            biggestView.setText("Biggest file: " + model.biggestName + " — "
                    + Friendly.formatBytes(model.biggestSize));

            if (!query.isEmpty()) {
                renderSearch();
                return;
            }
            int folderLimit = showAllFolders
                    ? model.folders.size()
                    : Math.min(FOLDER_CAP, model.folders.size());
            for (int i = 0; i < folderLimit; i++) {
                if (i > 0) container.addView(hairline(26));
                renderFolder(model.folders.get(i));
            }
            if (!showAllFolders && model.folders.size() > FOLDER_CAP) {
                container.addView(moreRow("Show all "
                        + counted(model.folders.size(), "folder", "folders"), () -> {
                    showAllFolders = true;
                    dirty = true;
                    render();
                }, false));
            }
        }

        private void renderFolder(EntryGroups.Folder folder) {
            boolean open = expanded.contains(folder.path);
            container.addView(folderHeader(folder, open));
            if (!open) return;
            container.addView(buildFolderBody(folder));
        }

        /** The file rows of one open folder, in their own container
         *  so opening/closing the folder can animate its height. */
        private LinearLayout buildFolderBody(EntryGroups.Folder folder) {
            LinearLayout body = new LinearLayout(MainActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            body.setTag(folder);
            boolean all = showAllFiles.contains(folder.path);
            int limit = all ? folder.files.size()
                    : Math.min(FILE_CAP, folder.files.size());
            for (int i = 0; i < limit; i++) {
                EntryGroups.Item item = folder.files.get(i);
                body.addView(hairline(26));
                View row = fileRow(item.baseName, item.size);
                row.setPadding(dp(26), row.getPaddingTop(), 0, row.getPaddingBottom());
                body.addView(row);
            }
            if (folder.files.size() > FILE_CAP) {
                body.addView(hairline(26));
                if (!all) {
                    body.addView(moreRow("Show all "
                            + counted(folder.files.size(), "file", "files"), () -> {
                        showAllFiles.add(folder.path);
                        dirty = true;
                        render();
                    }, true));
                } else {
                    body.addView(moreRow("Show less", () -> {
                        showAllFiles.remove(folder.path);
                        dirty = true;
                        render();
                    }, true));
                }
            }
            return body;
        }

        /** Opens or closes a folder with a smooth height + fade
         *  animation (transform/alpha and one layout pass on the
         *  body only — cheap even for the 100-row cap). */
        private void toggleFolder(EntryGroups.Folder folder, View header,
                                  ImageView chevron) {
            if (animating) return;
            boolean open = expanded.contains(folder.path);
            if (!PressFx.animationsEnabled()) {
                if (open) expanded.remove(folder.path);
                else expanded.add(folder.path);
                dirty = true;
                render();
                return;
            }
            int idx = container.indexOfChild(header);
            if (open) {
                expanded.remove(folder.path);
                animateChevron(chevron, false);
                View body = (idx >= 0 && idx + 1 < container.getChildCount())
                        ? container.getChildAt(idx + 1) : null;
                if (body != null && body.getTag() == folder) {
                    animateCollapse((LinearLayout) body);
                } else {
                    dirty = true;
                    render();
                }
            } else {
                expanded.add(folder.path);
                animateChevron(chevron, true);
                if (idx < 0) {
                    dirty = true;
                    render();
                    return;
                }
                LinearLayout body = buildFolderBody(folder);
                container.addView(body, idx + 1);
                animateExpand(body);
            }
        }

        private void animateChevron(ImageView chevron, boolean open) {
            chevron.animate().cancel();
            chevron.animate().rotation(open ? 90 : 0)
                    .setDuration(200).setInterpolator(easeOut).start();
        }

        private void animateExpand(final LinearLayout body) {
            animating = true;
            int widthSpec = container.getWidth() > 0
                    ? View.MeasureSpec.makeMeasureSpec(container.getWidth(),
                            View.MeasureSpec.EXACTLY)
                    : View.MeasureSpec.makeMeasureSpec(0,
                            View.MeasureSpec.UNSPECIFIED);
            body.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0,
                    View.MeasureSpec.UNSPECIFIED));
            final int target = body.getMeasuredHeight();
            final LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) body.getLayoutParams();
            lp.height = 0;
            body.setLayoutParams(lp);
            body.setAlpha(0f);
            ValueAnimator va = ValueAnimator.ofInt(0, target);
            va.setDuration(240);
            va.setInterpolator(easeOut);
            va.addUpdateListener(a -> {
                lp.height = (Integer) a.getAnimatedValue();
                body.setLayoutParams(lp);
                body.setAlpha(a.getAnimatedFraction());
            });
            va.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    lp.height = LinearLayout.LayoutParams.WRAP_CONTENT;
                    body.setLayoutParams(lp);
                    body.setAlpha(1f);
                    animating = false;
                }
                @Override public void onAnimationCancel(Animator animation) {
                    onAnimationEnd(animation);
                }
            });
            va.start();
        }

        private void animateCollapse(final LinearLayout body) {
            animating = true;
            final LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) body.getLayoutParams();
            ValueAnimator va = ValueAnimator.ofInt(body.getHeight(), 0);
            va.setDuration(200);
            va.setInterpolator(new DecelerateInterpolator());
            va.addUpdateListener(a -> {
                lp.height = (Integer) a.getAnimatedValue();
                body.setLayoutParams(lp);
                body.setAlpha(1f - a.getAnimatedFraction());
            });
            va.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    container.removeView(body);
                    animating = false;
                }
                @Override public void onAnimationCancel(Animator animation) {
                    onAnimationEnd(animation);
                }
            });
            va.start();
        }

        private View folderHeader(EntryGroups.Folder folder, boolean open) {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));
            row.setClickable(true);

            ImageView chevron = new ImageView(MainActivity.this);
            chevron.setImageResource(R.drawable.ic_chevron);
            chevron.setColorFilter(themeColor(R.attr.appInkSoft));
            int chev = dp(20);
            chevron.setLayoutParams(new LinearLayout.LayoutParams(chev, chev));
            chevron.setRotation(open ? 90 : 0);
            row.addView(chevron);

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tp.setMarginStart(dp(6));
            texts.setLayoutParams(tp);
            TextView tvName = new TextView(MainActivity.this);
            tvName.setText(folder.path.isEmpty() ? "Files" : folder.path);
            tvName.setTextColor(themeColor(R.attr.appInk));
            tvName.setTextSize(15);
            tvName.setSingleLine(true);
            tvName.setEllipsize(TextUtils.TruncateAt.START);
            texts.addView(tvName);
            TextView tvCount = new TextView(MainActivity.this);
            tvCount.setText(counted(folder.count(), "file", "files"));
            tvCount.setTextColor(themeColor(R.attr.appInkSoft));
            tvCount.setTextSize(13);
            texts.addView(tvCount);
            row.addView(texts);

            TextView tvSize = new TextView(MainActivity.this);
            tvSize.setText(Friendly.formatBytes(folder.totalSize));
            tvSize.setTextColor(themeColor(R.attr.appInkSoft));
            tvSize.setTextSize(14);
            tvSize.setGravity(Gravity.END);
            row.addView(tvSize);

            PressFx.attach(row);
            row.setOnClickListener(v -> toggleFolder(folder, row, chevron));
            return row;
        }

        private void renderSearch() {
            List<EntryGroups.Item> matches = EntryGroups.search(model, query);
            if (matches.isEmpty()) {
                container.addView(plainRow("No files match that name."));
                return;
            }
            int limit = Math.min(SEARCH_CAP, matches.size());
            for (int i = 0; i < limit; i++) {
                if (i > 0) container.addView(hairline(0));
                container.addView(searchRow(matches.get(i)));
            }
            if (matches.size() > SEARCH_CAP) {
                container.addView(plainRow("And " + formatCount(matches.size() - SEARCH_CAP)
                        + " more matches — keep typing to narrow the list."));
            }
        }

        private View searchRow(EntryGroups.Item item) {
            LinearLayout box = new LinearLayout(MainActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.addView(fileRow(item.baseName, item.size));
            if (!item.folder.isEmpty()) {
                TextView tvFolder = new TextView(MainActivity.this);
                tvFolder.setText("in " + item.folder);
                tvFolder.setTextColor(themeColor(R.attr.appInkSoft));
                tvFolder.setTextSize(12);
                tvFolder.setSingleLine(true);
                tvFolder.setEllipsize(TextUtils.TruncateAt.START);
                box.addView(tvFolder);
            }
            return box;
        }

        private View moreRow(String text, Runnable action, boolean indent) {
            TextView tv = new TextView(MainActivity.this);
            tv.setText(text);
            tv.setTextColor(themeColor(R.attr.appAccent));
            tv.setTextSize(14);
            tv.setPadding(indent ? dp(26) : 0, dp(8), 0, dp(8));
            tv.setClickable(true);
            PressFx.attach(tv);
            tv.setOnClickListener(v -> action.run());
            return tv;
        }

        private View plainRow(String text) {
            TextView tv = new TextView(MainActivity.this);
            tv.setText(text);
            tv.setTextColor(themeColor(R.attr.appInkSoft));
            tv.setTextSize(14);
            tv.setPadding(0, dp(8), 0, dp(8));
            return tv;
        }

        private String counted(long n, String one, String many) {
            return formatCount(n) + " " + (n == 1 ? one : many);
        }

        private String formatCount(long n) {
            return String.format(Locale.US, "%,d", n);
        }
    }


    // Less scrolling (v0.11): a sticky copy of the main button
    // appears above the tab bar whenever the real main button is
    // below the fold, so the next step is always one tap away.
    // It mirrors the real button's text/enabled state and simply
    // presses it. Expandable sections keep long lists and
    // secondary options folded until asked for.
    private Button stickyPrimary;
    private Button stickyTarget;
    private final Handler stickyHandler =
            new Handler(Looper.getMainLooper());
    private final Runnable stickyTick = new Runnable() {
        @Override public void run() {
            refreshStickyPrimary();
            stickyHandler.postDelayed(this, 350);
        }
    };

    private void setupLessScrolling(int[] primaryIds) {
        stickyPrimary = findViewById(R.id.btnStickyPrimary);
        stickyPrimary.setOnClickListener(v -> {
            if (stickyTarget != null && stickyTarget.isShown()) {
                stickyTarget.performClick();
            }
        });
        stickyPrimary.setTag(primaryIds);
        stickyHandler.post(stickyTick);
    }

    private void refreshStickyPrimary() {
        if (stickyPrimary == null) return;
        View job = findViewById(R.id.jobBar);
        if (job != null && job.getVisibility() == View.VISIBLE) {
            stickyPrimary.setVisibility(View.GONE);
            return;
        }
        int rootH = findViewById(android.R.id.content).getHeight();
        if (rootH <= 0) return;
        int fold = rootH - dp(176);
        Button best = null;
        int bestTop = Integer.MAX_VALUE;
        int[] loc = new int[2];
        for (int id : (int[]) stickyPrimary.getTag()) {
            View v = findViewById(id);
            if (!(v instanceof Button) || !v.isShown()) continue;
            v.getLocationOnScreen(loc);
            if (loc[1] >= fold && loc[1] < bestTop) {
                best = (Button) v;
                bestTop = loc[1];
            }
        }
        if (best == null) {
            stickyTarget = null;
            stickyPrimary.setVisibility(View.GONE);
            return;
        }
        stickyTarget = best;
        stickyPrimary.setText(best.getText());
        stickyPrimary.setEnabled(best.isEnabled());
        stickyPrimary.setVisibility(View.VISIBLE);
    }

    private void wireToggle(int buttonId, int boxId,
                            String showText, String hideText) {
        Button btn = findViewById(buttonId);
        View box = findViewById(boxId);
        if (btn == null || box == null) return;
        btn.setOnClickListener(v -> {
            boolean show = box.getVisibility() != View.VISIBLE;
            box.setVisibility(show ? View.VISIBLE : View.GONE);
            btn.setText(show ? hideText : showText);
        });
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void fillDoneList(ExtractionState state) {
        // refreshUi() runs on every return to the app; with the
        // same finished job on screen there is nothing to redo —
        // copying thousands of file names into a fresh list each
        // time was pure UI-thread churn.
        if (state.files == lastDoneSource) return;
        lastDoneSource = state.files;
        // Same grouped-by-folder list as the confirm screen: a big
        // ZIP can hold thousands of files, so never one flat list.
        List<EntryGroups.Item> items = new ArrayList<>();
        for (ExtractionState.FileItem item : state.files) {
            items.add(new EntryGroups.Item(item.name, item.size));
        }
        if (doneGrouped.setData(state.files, items)) {
            etDoneSearch.setText("");
        }
        doneGrouped.render();
    }

    /** Plain per-file results: "OK" or "Damaged". Shown only on demand. */
    private void fillDetails(ExtractionState state) {
        tvDetails.setVisibility(View.GONE);
        btnDetails.setText("See details");
        if (state.simpleResult != null) {
            if (state.simpleResult == lastDetailsBuiltFor) return;
            lastDetailsBuiltFor = state.simpleResult;
            lastDetailsError = null;
            StringBuilder sb = new StringBuilder();
            for (SimpleArchive.EntryResult er : state.simpleResult.entries) {
                sb.append(er.ok ? "OK" : "Skipped").append(" — ")
                        .append(er.name).append('\n');
            }
            if (state.simpleResult.failedEntry != null) {
                sb.append("\nOne file failed its check and was removed: ")
                        .append(state.simpleResult.failedEntry);
            }
            tvDetails.setText(sb.toString().trim());
            return;
        }
        if (state.result == null) {
            tvDetails.setText("");
            lastDetailsBuiltFor = null;
            lastDetailsError = null;
            return;
        }
        // The text is one line per file — rebuilding it on every
        // refreshUi() (every return to the app) for a job with tens
        // of thousands of files was pure UI-thread churn. Build it
        // once per result.
        if (state.result == lastDetailsBuiltFor
                && (state.errorMessage == null
                        ? lastDetailsError == null
                        : state.errorMessage.equals(lastDetailsError))) {
            return;
        }
        lastDetailsBuiltFor = state.result;
        lastDetailsError = state.errorMessage;
        StringBuilder sb = new StringBuilder();
        for (SpaceExtractor.EntryResult er : state.result.entries) {
            sb.append(er.ok ? "OK" : "Damaged").append(" — ").append(er.name).append('\n');
        }
        sb.append("\nTotal space saved: ").append(Friendly.formatBytes(state.result.totalFreed));
        if (state.errorMessage != null) {
            sb.append("\n\n").append(state.errorMessage);
        }
        tvDetails.setText(sb.toString().trim());
    }
}
