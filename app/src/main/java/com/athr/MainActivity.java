package com.athr;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.CheckBox;
import android.widget.PopupWindow;
import android.view.Gravity;
import android.util.DisplayMetrics;
import android.graphics.drawable.ColorDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Layout;
import android.text.TextPaint;
import android.text.style.ReplacementSpan;
import android.util.Log;
import android.util.LruCache;
import android.util.JsonReader;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.Manifest;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.style.ForegroundColorSpan;
import android.text.style.ScaleXSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.snackbar.Snackbar;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The whole app: home, sura list, reader, tafsir sheet, bookmarks, about.
 *
 * Everything lives in this one file on purpose. The database is a nested
 * SQLiteOpenHelper that builds its schema and fills it from the gzipped seed
 * in assets/seed on first launch; the six tafsirs stay in assets/tafsir/ as one
 * gzip pack per sura and are read on demand.
 */
public class MainActivity extends AppCompatActivity implements AyahActions, PageActions {

    private static final String TAG = "AthrReader";

    // ---------------------------------------------------------------- prayer times

    private static final int REQ_PRAYER_LOCATION = 4711;
    /** Cairo, used only until a fix arrives or when the phone refuses location. */
    private static final double PRAYER_FALLBACK_LAT = 30.0444;
    private static final double PRAYER_FALLBACK_LNG = 31.2357;
    private static final int[] PRAYER_ICONS = {
            R.drawable.ic_prayer_fajr, R.drawable.ic_prayer_sunrise, R.drawable.ic_prayer_dhuhr,
            R.drawable.ic_prayer_asr, R.drawable.ic_prayer_maghrib, R.drawable.ic_prayer_isha};

    private double prayerLat = PRAYER_FALLBACK_LAT;
    private double prayerLng = PRAYER_FALLBACK_LNG;
    private String prayerPlace = "";
    private boolean prayerHasFix = false;
    private boolean prayerAsked = false;
    /** True while the pin is asking for a fresh fix, so a second tap does nothing. */
    private boolean prayerRefreshing = false;
    private View prayerHero;
    private int[] prayerToday;
    private int prayerDay = -1;
    private final Handler prayerHandler = new Handler(Looper.getMainLooper());
    private Runnable prayerTicker;
    /** Gives up on a refresh that never produced a fix, and puts the place back. */
    private final Runnable prayerRefreshTimeout = new Runnable() {
        @Override
        public void run() {
            if (!prayerRefreshing) {
                return;
            }
            prayerRefreshing = false;
            if (prayerHero == null) {
                return;
            }
            ((TextView) prayerHero.findViewById(R.id.hero_place))
                    .setText(prayerPlace.isEmpty() ? "موقعك الحالي" : prayerPlace);
            toast("لم يصل موقع جديد. تأكد أن تحديد الموقع مفتوح");
        }
    };
    private static final String BASMALA = "بِسۡمِ ٱللَّهِ ٱلرَّحۡمَٰنِ ٱلرَّحِيمِ";
    private static final int AYAH_COUNT = 6236;

    private FrameLayout container;
    private BottomNavigationView bottomNav;
    private DbHelper db;

    // ---- recitation. One place to change the source and the reciter list.
    private static final String RECITATION_BASE = "https://everyayah.com/data/";
    /** Every folder here is complete for all 6,236 ayahs; the order is the picker's order. */
    private static final String[][] RECITERS = {
            {"عبد الباسط عبد الصمد (مرتل)", "Abdul_Basit_Murattal_192kbps"},
            {"محمود خليل الحصري", "Husary_128kbps"},
            {"محمد صديق المنشاوي (مرتل)", "Minshawy_Murattal_128kbps"},
            {"مشاري راشد العفاسي", "Alafasy_128kbps"},
            {"عبد الرحمن السديس", "Abdurrahmaan_As-Sudais_192kbps"},
            {"سعود الشريم", "Saood_ash-Shuraym_128kbps"},
            {"ماهر المعيقلي", "MaherAlMuaiqly128kbps"},
            {"محمد أيوب", "Muhammad_Ayyoub_128kbps"},
            {"ياسر الدوسري", "Yasser_Ad-Dussary_128kbps"},
            {"محمود علي البنا", "mahmoud_ali_al_banna_32kbps"},
            {"علي عبد الرحمن الحذيفي", "Hudhaify_128kbps"},
            {"أحمد بن علي العجمي", "Ahmed_ibn_Ali_al-Ajamy_128kbps_ketaballah.net"},
            {"أبو بكر الشاطري", "Abu_Bakr_Ash-Shaatree_128kbps"},
            {"سعد الغامدي", "Ghamadi_40kbps"},
            {"عبد الله عواد الجهني", "Abdullaah_3awwaad_Al-Juhaynee_128kbps"},
            {"علي جابر", "Ali_Jaber_64kbps"},
            {"محمد محمود الطبلاوي", "Mohammad_al_Tablaway_128kbps"},
            {"هاني الرفاعي", "Hani_Rifai_192kbps"},
            {"عبد المحسن القاسم", "Muhsin_Al_Qasim_192kbps"},
            {"خالد عبد الله القحطاني", "Khaalid_Abdullaah_al-Qahtaanee_192kbps"},
    };
    /**
     * The picker's order before the list grew to twenty, kept only to migrate a choice that
     * was saved as an index: the folder is what identifies a reciter, so a saved choice is
     * stored by folder from now on and no reordering can silently change it.
     */
    private static final String[] LEGACY_RECITER_FOLDERS = {
            "Alafasy_128kbps",
            "Husary_128kbps",
            "Minshawy_Murattal_128kbps",
            "Abdul_Basit_Murattal_192kbps",
            "Abdurrahmaan_As-Sudais_192kbps",
            "Saood_ash-Shuraym_128kbps",
            "MaherAlMuaiqly128kbps",
            "Muhammad_Ayyoub_128kbps",
            "Yasser_Ad-Dussary_128kbps",
    };
    private static final String PREFS = "athr";
    private static final String PREF_RECITER = "reciter";
    private static final String TRACK_BOARD = "board";
    private static final String TRACK_REVIEW = "review";
    private static final String PREF_CONTINUE_TRACK = "continue_track";
    private static final String PREF_REVIEW_SURA = "review_sura";
    private static final String PREF_REVIEW_AYAH = "review_ayah";

    private MediaPlayer reciter;
    private int chosenReciter;
    private int playingSura;
    private int playingAyah;
    private int lastAyahOfSura;
    private boolean recitationWanted;
    private View recitationBar;
    private TextView recitationRef;
    private TextView recitationReciter;
    private ImageView recitationToggle;
    private View recitationFooter;
    private PopupWindow playerPill;
    private PageAdapter readerAdapter;
    /** The memorisation mode and its two controls. */
    private final Tasmee3 tasmee3 = new Tasmee3();
    private View tasmee3Bar;
    private TextView tasmee3ToggleLabel;
    /** The reader's pager, and a refresh waiting for it to be idle. */
    private RecyclerView readerList;
    private boolean readerRefreshPending;
    /** How long the launch screen stays, at least. */
    private static final long SPLASH_MS = 1600;
    private long splashShownAt;
    private boolean splashShowing;
    private Typeface quranTypeface;

    private final Map<Integer, Integer> tajweedColors = new HashMap<>();
    private final List<TajweedClass> tajweedClasses = new ArrayList<>();
    private final List<TafsirSource> tafsirSources = new ArrayList<>();
    /** The rows of the tafsir library, by edition, so a download can update its own row. */
    private final Map<String, TafsirRow> tafsirRows = new HashMap<>();
    /** The download in flight, if any: one at a time, so the progress is never ambiguous. */
    private TafsirDownload tafsirDownload;
    /** The same, for the hadith books. */
    private final Map<String, TafsirRow> hadithRows = new HashMap<>();
    /** First and last hadiths per chapter, cached for next-chapter navigation. */
    private final Map<String, Map<Integer, HadithSectionBounds>> hadithChapterIndex = new HashMap<>();
    private CollectionDownload hadithDownload;
    /** The rows of the sharh library, by book, so a download can update its own row. */
    private final Map<String, TafsirRow> sharhRows = new HashMap<>();
    private SharhDownload sharhDownload;
    /** The hadith of the day, and the day it was picked for, so it is read once a day. */
    private JSONArray hadithOfDay;
    private HadithBook hadithOfDayBook;
    private int hadithOfDayKey = -1;
    private final Map<String, Map<Integer, String>> tafsirCache =
            new LinkedHashMap<String, Map<Integer, String>>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Map<Integer, String>> eldest) {
                    return size() > 6;
                }
            };

    private AyahAdapter currentAdapter;
    private int currentSura = 0;
    private int currentPage = 1;
    private String activeReadingTrack = TRACK_BOARD;
    private int lastSavedAyah = -1;
    private int lastSavedPage = -1;

    // ------------------------------------------------------------------ life

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // the launch theme is dark green for the system splash; from here the app's own theme
        setTheme(R.style.Theme_Athr);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        container = findViewById(R.id.screen_container);
        bottomNav = findViewById(R.id.bottom_nav);
        quranTypeface = ResourcesCompat.getFont(this, R.font.uthmanic_hafs);
        // the splash is the launch screen: shown from the first frame and left once the data
        // is ready and the minimum time has passed. A recreation skips the wait.
        splashShownAt = System.currentTimeMillis();
        if (savedInstanceState == null) {
            splashShowing = true;
            setScreen(inflate(R.layout.screen_splash));
            bottomNav.setVisibility(View.GONE);
        } else {
            // a recreation has already shown the launch screen: go straight to the app
            setScreen(inflate(R.layout.view_loading));
        }

        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_home) {
                showHome();
                return true;
            }
            if (id == R.id.nav_mushaf) {
                showSuraList();
                return true;
            }
            if (id == R.id.nav_bookmarks) {
                showBookmarks();
                return true;
            }
            if (id == R.id.nav_hadiths) {
                showHadithBooks();
                return true;
            }
            if (id == R.id.nav_audio) {
                comingSoon("الصوت");
                return true;
            }
            return false;
        });

        new Thread(() -> {
            DbHelper helper = new DbHelper(getApplicationContext());
            helper.getWritableDatabase();
            List<TajweedClass> classes = helper.tajweedClasses();
            List<TafsirSource> sources = helper.tafsirSources();
            final Map<Integer, Integer> colors = new HashMap<>();
            for (TajweedClass c : classes) {
                try {
                    colors.put(c.id, Color.parseColor(c.color));
                } catch (IllegalArgumentException ignored) {
                    // a malformed colour in the seed leaves that rule uncoloured
                }
            }
            final boolean dataMissing = helper.coreDataMissing();
            runOnUiThread(() -> {
                db = helper;
                tajweedClasses.clear();
                tajweedClasses.addAll(classes);
                tafsirSources.clear();
                tafsirSources.addAll(sources);
                tajweedColors.clear();
                tajweedColors.putAll(colors);
                long shownFor = System.currentTimeMillis() - splashShownAt;
                long wait = splashShowing ? Math.max(0, SPLASH_MS - shownFor) : 0;
                container.postDelayed(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    splashShowing = false;
                    showHome();
                    if (dataMissing) {
                        showDataProblem();
                    }
                }, wait);
            });
        }).start();
    }

    /**
     * Says so, in one line, when the Quran data could not be read. A blank mushaf with
     * no explanation is the one outcome this app must never leave him with.
     */
    private void showDataProblem() {
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("بيانات القرآن غير محمّلة")
                .setMessage("لم تُقرأ ملفات بيانات القرآن المرفقة بالتطبيق، فلن تظهر السور ولا صفحات المصحف."
                        + " أعد تثبيت التطبيق، وإن تكرر ذلك فأبلغ عن المشكلة.")
                .setPositiveButton("حسناً", null)
                .show();
    }

    @Override
    public void onBackPressed() {
        if (splashShowing) {
            // the launch screen is not a screen to go back from: leaving it here would show
            // the app before the data is ready
            return;
        }
        View visible = container.getChildCount() > 0 ? container.getChildAt(0) : null;
        if (visible != null && visible.getTag() instanceof HadithNavState) {
            HadithNavState nav = (HadithNavState) visible.getTag();
            if (nav.screen == HADITH_NAV_DETAIL) {
                showHadithList(nav.book, nav.section);
                return;
            }
            if (nav.screen == HADITH_NAV_LIST) {
                if (nav.section < 0) {
                    showHadithBooks();
                } else {
                    showHadithChapters(nav.book);
                }
                return;
            }
            if (nav.screen == HADITH_NAV_CHAPTERS) {
                showHadithBooks();
                return;
            }
            if (nav.screen == HADITH_NAV_BOOKS) {
                showHome();
                bottomNav.getMenu().findItem(R.id.nav_home).setChecked(true);
                return;
            }
        }
        if (!(container.getChildCount() > 0 && container.getChildAt(0).getId() == R.id.home_root)) {
            showHome();
            bottomNav.getMenu().findItem(R.id.nav_home).setChecked(true);
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------ navigation

    private View inflate(int layout) {
        return LayoutInflater.from(this).inflate(layout, container, false);
    }

    private void setScreen(View view) {
        // the reader is the only screen that plays: leaving it releases the player
        if (view.findViewById(R.id.ayah_list) == null) {
            releaseRecitation();
        }
        // the countdown ticks only while the home hero is the screen on show
        if (view.findViewById(R.id.prayer_hero) == null) {
            stopPrayerTicker();
            prayerHero = null;
        }
        container.removeAllViews();
        container.addView(view);
    }

    @Override
    protected void onDestroy() {
        releaseRecitation();
        stopPrayerTicker();
        super.onDestroy();
    }

    /**
     * Repaints the page the reader is showing, so a bookmark ribbon appears or goes the
     * moment the bookmark is added or removed.
     */
    private void refreshReaderPage() {
        refreshReaderPage(false);
    }

    private void refreshReaderPage(boolean bookmarksChanged) {
        if (readerAdapter == null || readerList == null || container == null
                || container.getChildCount() == 0) {
            return;
        }
        if (container.getChildAt(0).findViewById(R.id.ayah_list) == null) {
            return;
        }
        if (bookmarksChanged) {
            readerAdapter.invalidateBookmarkContent();
        }
        readerRefreshPending = true;
        scheduleReaderRefresh();
    }

    /**
     * Runs the pending refresh on the next frame, but only while the pager is idle. A
     * RecyclerView notification during a settle leaves the snap helper mid-transition, which
     * is what wedged the reader: the page was marked, the pager stopped settling, and nothing
     * scrolled afterwards. When the pager is busy the refresh stays pending and the scroll
     * listener calls back here the moment it reports idle.
     */
    private void scheduleReaderRefresh() {
        if (!readerRefreshPending || readerList == null) {
            return;
        }
        readerList.postOnAnimation(() -> {
            if (!readerRefreshPending || readerList == null) {
                return;
            }
            if (readerList.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) {
                Log.d(TAG, "RIB refresh waiting: pager state=" + readerList.getScrollState());
                return;
            }
            readerRefreshPending = false;
            rebindVisiblePage();
        });
    }

    /**
     * Rebuilds the rows of the page that is on screen, in place. No RecyclerView
     * notification at all, so the pager never sees an item change and cannot be left
     * mid-settle; the page keeps its position and its size because only its row children are
     * replaced. The notification is the fallback for the case where the page has no live
     * holder to rebuild.
     */
    private void rebindVisiblePage() {
        if (readerAdapter == null || readerList == null) {
            return;
        }
        if (!(readerList.getLayoutManager() instanceof LinearLayoutManager)) {
            return;
        }
        LinearLayoutManager manager = (LinearLayoutManager) readerList.getLayoutManager();
        int index = manager.findFirstVisibleItemPosition();
        if (index == RecyclerView.NO_POSITION || index >= readerAdapter.getItemCount()) {
            return;
        }
        RecyclerView.ViewHolder holder = readerList.findViewHolderForAdapterPosition(index);
        if (holder instanceof PageAdapter.VH) {
            readerAdapter.onBindViewHolder((PageAdapter.VH) holder, index);
            Log.d(TAG, "RIB refresh in place index=" + index + " page=" + (index + 1));
            return;
        }
        readerAdapter.notifyItemChanged(index);
        Log.d(TAG, "RIB refresh notify index=" + index + " page=" + (index + 1));
    }

    // ------------------------------------------------------------ memorisation

    private void toggleTasmee3() {
        tasmee3.on = !tasmee3.on;
        if (tasmee3.on) {
            Ayah start = db == null ? null : db.firstAyahOnPage(currentPage);
            tasmee3.sura = start == null ? 0 : start.sura;
            tasmee3.ayah = start == null ? 0 : start.ayah;
            tasmee3.clear();
        }
        Log.d(TAG, "TSM " + (tasmee3.on ? "on" : "off") + " sura=" + tasmee3.sura
                + " from=" + tasmee3.ayah + " page=" + currentPage);
        applyTasmee3Chrome();
        refreshReaderPage();
    }

    private void applyTasmee3Chrome() {
        if (tasmee3Bar != null) {
            tasmee3Bar.setVisibility(tasmee3.on ? View.VISIBLE : View.GONE);
        }
        if (tasmee3ToggleLabel != null) {
            tasmee3ToggleLabel.setText(tasmee3.on ? "إنهاء التسميع" : "تسميع");
        }
    }

    private void tasmee3NextAyah() {
        Ayah cursor = tasmee3Cursor();
        if (cursor == null) {
            return;
        }
        int words = wordCount(cursor.text);
        tasmee3.show(cursor.sura, cursor.ayah, words);
        Log.d(TAG, "TSM ayah " + cursor.sura + ":" + cursor.ayah + " revealed, words=" + words);
        advanceTasmee3(cursor);
    }

    private void tasmee3NextWord() {
        Ayah cursor = tasmee3Cursor();
        if (cursor == null) {
            return;
        }
        int words = wordCount(cursor.text);
        int shown = tasmee3.shown(cursor.sura, cursor.ayah);
        if (shown >= words) {
            advanceTasmee3(cursor);
            return;
        }
        tasmee3.show(cursor.sura, cursor.ayah, shown + 1);
        Log.d(TAG, "TSM word " + cursor.sura + ":" + cursor.ayah + " " + (shown + 1) + "/" + words);
        if (shown + 1 >= words) {
            advanceTasmee3(cursor);
        } else {
            refreshReaderPage();
        }
    }

    /** The ayah the mode is working on: the first one that still has a hidden word. */
    private Ayah tasmee3Cursor() {
        if (!tasmee3.on || db == null || tasmee3.sura == 0) {
            return null;
        }
        Ayah cursor = db.ayah(tasmee3.sura, tasmee3.ayah);
        if (cursor == null) {
            tasmee3Finished();
        }
        return cursor;
    }

    private void advanceTasmee3(Ayah revealed) {
        Sura info = db.sura(tasmee3.sura);
        int last = info == null ? revealed.ayah : info.ayahCount;
        if (revealed.ayah >= last) {
            tasmee3Finished();
            refreshReaderPage();
            return;
        }
        tasmee3.ayah = revealed.ayah + 1;
        Ayah next = db.ayah(tasmee3.sura, tasmee3.ayah);
        if (next != null && next.page != currentPage) {
            scrollReaderTo(next.page);
        } else {
            refreshReaderPage();
        }
    }

    private void tasmee3Finished() {
        toast("انتهت السورة");
        Log.d(TAG, "TSM finished sura=" + tasmee3.sura);
    }

    private void scrollReaderTo(int page) {
        if (readerList == null || !(readerList.getLayoutManager() instanceof LinearLayoutManager)) {
            return;
        }
        ((LinearLayoutManager) readerList.getLayoutManager())
                .scrollToPositionWithOffset(Math.max(0, page - 1), 0);
        currentPage = page;
        Log.d(TAG, "TSM scroll page=" + page);
    }

    private static int wordCount(String text) {
        if (text == null) {
            return 0;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return 0;
        }
        return trimmed.split("\\s+").length;
    }

    private void checkNavItem(int id) {
        bottomNav.getMenu().findItem(id).setChecked(true);
    }

    private void enterFullScreen() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        bottomNav.setVisibility(View.GONE);
    }

    private void exitFullScreen() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        bottomNav.setVisibility(View.VISIBLE);
    }

    private void bindContinueCard(View home) {
        TextView title = home.findViewById(R.id.continue_title);
        TextView meta = home.findViewById(R.id.continue_meta);
        com.google.android.material.progressindicator.LinearProgressIndicator progress =
                home.findViewById(R.id.continue_progress);
        LinearLayout content = (LinearLayout) title.getParent();
        int headingIndex = content.indexOfChild(title) - 1;
        TextView heading = (TextView) content.getChildAt(headingIndex);
        content.removeViewAt(headingIndex);

        LinearLayout headingRow = new LinearLayout(this);
        headingRow.setOrientation(LinearLayout.HORIZONTAL);
        headingRow.setGravity(Gravity.CENTER_VERTICAL);
        headingRow.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        content.addView(headingRow, headingIndex, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        heading.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        headingRow.addView(heading, headingParams);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        tabs.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        headingRow.addView(tabs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView boardTab = continueTab("اللوح");
        TextView reviewTab = continueTab("مراجعة");
        LinearLayout.LayoutParams boardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        boardParams.setMargins(dp(2), 0, dp(2), 0);
        LinearLayout.LayoutParams reviewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        reviewParams.setMargins(dp(2), 0, dp(2), 0);
        tabs.addView(boardTab, boardParams);
        tabs.addView(reviewTab, reviewParams);

        String savedTrack = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(PREF_CONTINUE_TRACK, TRACK_BOARD);
        activeReadingTrack = TRACK_REVIEW.equals(savedTrack) ? TRACK_REVIEW : TRACK_BOARD;

        Runnable refresh = () -> {
            updateContinueTab(boardTab, TRACK_BOARD.equals(activeReadingTrack));
            updateContinueTab(reviewTab, TRACK_REVIEW.equals(activeReadingTrack));
            Ayah last = continueAyah(activeReadingTrack);
            if (last == null) {
                title.setText("ابدأ من سورة الفاتحة");
                meta.setText("");
                progress.setProgressCompat(1, false);
                return;
            }
            title.setText("سورة " + db.suraName(last.sura) + " · الآية " + arabic(last.ayah));
            meta.setText("الجزء " + arabic(last.juz) + " · الصفحة " + arabic(last.page)
                    + " · الحزب " + arabic(last.hizb));
            progress.setProgressCompat(Math.max(1, last.id * 100 / AYAH_COUNT), true);
        };

        boardTab.setOnClickListener(v -> selectContinueTrack(TRACK_BOARD, refresh));
        reviewTab.setOnClickListener(v -> selectContinueTrack(TRACK_REVIEW, refresh));
        home.findViewById(R.id.continue_card).setOnClickListener(v ->
                openAyah(continueAyah(activeReadingTrack)));
        refresh.run();
    }

    private TextView continueTab(String label) {
        TextView tab = new TextView(this);
        tab.setText(label);
        tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tab.setTypeface(null, Typeface.BOLD);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(dp(6), 0, dp(6), 0);
        tab.setClickable(true);
        tab.setFocusable(true);
        return tab;
    }

    private void updateContinueTab(TextView tab, boolean selected) {
        android.graphics.drawable.GradientDrawable background =
                new android.graphics.drawable.GradientDrawable();
        background.setColor(resColor(selected ? R.color.gold_bright : R.color.tile));
        background.setCornerRadius(dp(7));
        background.setStroke(dp(1), resColor(R.color.gold_accent));
        tab.setBackground(background);
        tab.setTextColor(resColor(selected ? R.color.app_bg : R.color.cream));
        tab.setSelected(selected);
        tab.setContentDescription(tab.getText() + (selected ? ", مختار" : ", اختر لعرض موضعه"));
    }

    private void selectContinueTrack(String track, Runnable refresh) {
        activeReadingTrack = TRACK_REVIEW.equals(track) ? TRACK_REVIEW : TRACK_BOARD;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(PREF_CONTINUE_TRACK, activeReadingTrack).apply();
        lastSavedAyah = -1;
        lastSavedPage = -1;
        refresh.run();
    }

    private Ayah continueAyah(String track) {
        int sura = 1;
        int ayah = 1;
        if (TRACK_REVIEW.equals(track)) {
            android.content.SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            sura = prefs.getInt(PREF_REVIEW_SURA, 1);
            ayah = prefs.getInt(PREF_REVIEW_AYAH, 1);
        } else {
            ReadingState state = db.readingState();
            sura = state.sura;
            ayah = state.ayah;
        }
        Ayah last = db.ayah(sura, ayah);
        return last != null ? last : db.ayah(1, 1);
    }

    private void saveTrackPosition(String track, int sura, int ayah, int page) {
        if (TRACK_REVIEW.equals(track)) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putInt(PREF_REVIEW_SURA, sura)
                    .putInt(PREF_REVIEW_AYAH, ayah)
                    .apply();
        } else {
            db.saveReadingState(sura, ayah, page);
        }
    }

    private void showHome() {
        exitFullScreen();
        View view = inflate(R.layout.screen_home);
        view.setId(R.id.home_root);

        bindContinueCard(view);
        Ayah last = continueAyah(TRACK_BOARD);

        // ayah of the day: a different ayah each day, stable within the day
        Calendar now = Calendar.getInstance();
        int dayKey = now.get(Calendar.YEAR) * 366 + now.get(Calendar.DAY_OF_YEAR);
        int ayahId = (dayKey * 37) % AYAH_COUNT + 1;
        Ayah daily = db.ayahById(ayahId);
        if (daily == null) {
            daily = db.ayah(1, 1);
        }
        final Ayah dailyAyah = daily;

        TextView ayaText = view.findViewById(R.id.aya_text);
        ayaText.setTypeface(quranTypeface);
        ayaText.setText(Tajweed.colorize(daily.text, daily.tajweed, tajweedColors));
        TextView ayaRef = view.findViewById(R.id.aya_ref);
        ayaRef.setText("سورة " + db.suraName(daily.sura) + " · الآية " + arabic(daily.ayah));

        view.findViewById(R.id.aya_tafsir).setOnClickListener(v -> showTafsir(dailyAyah.sura, dailyAyah.ayah));
        view.findViewById(R.id.aya_listen).setOnClickListener(v -> comingSoon("الاستماع"));
        view.findViewById(R.id.aya_save).setOnClickListener(v -> {
            boolean saved = db.toggleBookmark(dailyAyah.sura, dailyAyah.ayah, 0);
            toast(saved ? "حُفظت الآية في العلامات" : "أُزيلت الآية من العلامات");
        });

        view.findViewById(R.id.about_link).setOnClickListener(v -> showAbout());
        bindPrayerHero(view);
        bindHadithOfDay(view);

        GridLayout grid = view.findViewById(R.id.tiles_grid);
        addTile(grid, R.drawable.ic_book, "المصحف", () -> showSuraList());
        addTile(grid, R.drawable.ic_scroll, "التفسير",
                () -> showTafsir(last != null ? last.sura : 1, last != null ? last.ayah : 1));
        addTile(grid, R.drawable.ic_bookmark, "العلامات", () -> showBookmarks());
        addTile(grid, R.drawable.ic_scroll, "الأحاديث", () -> showHadithBooks());
        addTile(grid, R.drawable.ic_scroll, "قصص", () -> showStories());
        addTile(grid, R.drawable.ic_search, "البحث", () -> showSearch());
        addTile(grid, R.drawable.ic_settings, "الإعدادات", () -> showSettings());

        setScreen(view);
    }

    /**
     * The hadith of the day: one hadith out of everything he has installed, the same one
     * all day and a different one the next day. The day picks a collection first, rotating
     * through the installed ones, then a hadith inside it, so the pick is deterministic for
     * a date and an installed set without reading every pack. With nothing installed the
     * card stays hidden rather than showing an empty card.
     */
    private void bindHadithOfDay(View home) {
        final View card = home.findViewById(R.id.hadith_card);
        card.setVisibility(View.GONE);
        final List<HadithBook> installed = new ArrayList<>();
        for (HadithBook book : HADITH_BOOKS) {
            if (db.installedHadithIds().contains(book.id)) {
                installed.add(book);
            }
        }
        if (installed.isEmpty()) {
            return;
        }
        final Calendar now = Calendar.getInstance();
        final int dayKey = now.get(Calendar.YEAR) * 366 + now.get(Calendar.DAY_OF_YEAR);
        if (hadithOfDay != null && hadithOfDayBook != null && hadithOfDayKey == dayKey
                && installed.contains(hadithOfDayBook)) {
            fillHadithOfDay(card, hadithOfDayBook, hadithOfDay);
            return;
        }
        new Thread(() -> {
            // 53 is prime, so with fewer than 53 collections installed the day walks every
            // one of them before it repeats.
            final HadithBook book = installed.get((dayKey * 53) % installed.size());
            final int[] count = new int[]{0};
            forEachHadith(book.id, row -> {
                count[0]++;
                return true;
            });
            if (count[0] == 0) {
                Log.d(TAG, "hadith of the day: " + book.id + " has no rows");
                return;
            }
            final int pick = (dayKey * 37 + 11) % count[0];
            final JSONArray[] found = new JSONArray[]{null};
            final int[] index = new int[]{0};
            forEachHadith(book.id, row -> {
                if (index[0]++ == pick) {
                    found[0] = row;
                    return false;
                }
                return true;
            });
            final JSONArray row = found[0];
            if (row == null) {
                return;
            }
            Log.d(TAG, "hadith of the day " + book.id + " " + row.optInt(0) + " of "
                    + count[0] + ", " + installed.size() + " collections installed");
            runOnUiThread(() -> {
                hadithOfDay = row;
                hadithOfDayBook = book;
                hadithOfDayKey = dayKey;
                fillHadithOfDay(card, book, row);
            });
        }).start();
    }

    private void fillHadithOfDay(View card, HadithBook book, JSONArray row) {
        final int number = row.optInt(0);
        TextView text = card.findViewById(R.id.hadith_text);
        String matn = row.optString(2);
        text.setText(matn.length() > 240 ? matn.substring(0, 240) + "…" : matn);
        String grade = row.optString(4);
        String attribution = row.optString(3);
        TextView ref = card.findViewById(R.id.hadith_ref);
        ref.setText(book.nameAr + (grade.isEmpty() ? "" : " · " + grade)
                + (attribution.isEmpty() ? "" : " · " + attribution));
        // Only a hadith that carries an explanation offers one.
        TextView open = card.findViewById(R.id.hadith_open);
        open.setVisibility(row.optString(6).isEmpty() ? View.GONE : View.VISIBLE);
        card.setOnClickListener(v -> showHadith(book, number));
        open.setOnClickListener(v -> showHadith(book, number));
        card.setVisibility(View.VISIBLE);
    }


    // ---------------------------------------------------------------- settings

    private static final int REQ_NOTIFICATIONS = 4714;
    private MediaPlayer adhanPreview;
    /** Downloads in flight, by source key, so a row cannot start twice. */
    private final Map<String, AdhanDownload> adhanDownloads = new HashMap<>();
    private final Map<String, ImageView> adhanProgressLabels = new HashMap<>();
    /** The source currently being listened to, so a second tap on play stops it. */
    private String adhanPlayingKey;
    private final Map<String, ProgressBar> adhanProgressBars = new HashMap<>();

    private void showSettings() {
        exitFullScreen();
        View view = inflate(R.layout.screen_settings);
        view.findViewById(R.id.settings_back).setOnClickListener(v -> showHome());
        LinearLayout content = view.findViewById(R.id.settings_content);
        buildAdhanBlock(content);
        setScreen(view);
    }

    /**
     * The adhan block: a switch and the list of muezzins. Nothing else. The list is where a
     * muezzin is chosen, heard and downloaded, so the block does not repeat any of it.
     */
    private void buildAdhanBlock(LinearLayout content) {
        final float density = getResources().getDisplayMetrics().density;
        final int cream = ResourcesCompat.getColor(getResources(), R.color.cream, null);
        final int gold = ResourcesCompat.getColor(getResources(), R.color.gold_bright, null);
        final int cardColor = ResourcesCompat.getColor(getResources(), R.color.card, null);

        com.google.android.material.card.MaterialCardView card =
                new com.google.android.material.card.MaterialCardView(this);
        card.setCardBackgroundColor(cardColor);
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * density);
        box.setPadding(pad, pad, pad, pad);
        card.addView(box);
        content.addView(card);

        TextView heading = new TextView(this);
        heading.setText("الأذان");
        heading.setTextColor(gold);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        heading.setTypeface(null, Typeface.BOLD);
        box.addView(heading);

        SwitchCompat enable = new SwitchCompat(this);
        enable.setText("تشغيل الأذان عند دخول الوقت");
        enable.setTextColor(cream);
        enable.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        enable.setChecked(AdhanPrefs.enabled(this));
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        switchParams.topMargin = Math.round(10 * density);
        enable.setLayoutParams(switchParams);
        box.addView(enable);

        addMuezzinRow(box);

        TextView which = new TextView(this);
        which.setText("أي الصلوات تُسمَع");
        which.setTextColor(gold);
        which.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        LinearLayout.LayoutParams whichParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        whichParams.topMargin = Math.round(14 * density);
        which.setLayoutParams(whichParams);
        box.addView(which);

        for (final int prayer : AdhanPrefs.PRAYERS) {
            SwitchCompat row = new SwitchCompat(this);
            row.setText(PrayerTimes.NAMES[prayer]);
            row.setTextColor(cream);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            row.setChecked(AdhanPrefs.soundsFor(this, prayer));
            row.setOnCheckedChangeListener((button, checked) -> {
                AdhanPrefs.setSoundsFor(MainActivity.this, prayer, checked);
                AdhanScheduler.reschedule(MainActivity.this);
            });
            box.addView(row);
        }

        TextView exactNote = new TextView(this);
        exactNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams exactParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        exactParams.topMargin = Math.round(10 * density);
        exactNote.setLayoutParams(exactParams);
        if (AdhanScheduler.canScheduleExact(this)) {
            exactNote.setTextColor(ResourcesCompat.getColor(getResources(), R.color.sage, null));
            exactNote.setText("التنبيه الدقيق مسموح: يشتغل الأذان في وقته تماما ولو كان "
                    + "التطبيق مقفولا.");
        } else {
            exactNote.setTextColor(gold);
            exactNote.setText("التنبيه الدقيق غير مسموح على هذا الهاتف، فسيأتي الأذان متأخرا "
                    + "دقائق. اضغط هنا للسماح به.");
            exactNote.setOnClickListener(v -> {
                try {
                    Intent ask = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(ask);
                } catch (Throwable ignored) {
                    toast("افتح إعدادات الهاتف ثم التنبيهات والمنبهات واسمح بالتنبيهات الدقيقة");
                }
            });
        }
        box.addView(exactNote);

        enable.setOnCheckedChangeListener((button, checked) -> {
            AdhanPrefs.setEnabled(this, checked);
            if (checked) {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                            REQ_NOTIFICATIONS);
                }
                AdhanScheduler.reschedule(this);
            } else {
                AdhanScheduler.cancel(this);
                stopAdhanPreview();
            }
        });
    }

    /** The one line that opens the muezzin list, and shows who is chosen. */
    private void addMuezzinRow(LinearLayout box) {
        final float density = getResources().getDisplayMetrics().density;
        final TextView value = new TextView(this);
        final Runnable refresh = () -> {
            String name = AdhanPrefs.recordingName(this, PrayerTimes.DHUHR);
            value.setText(name.isEmpty() ? "لم يُختر بعد" : name);
        };

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Math.round(8 * density);
        row.setLayoutParams(params);
        row.setPadding(0, Math.round(10 * density), 0, Math.round(10 * density));

        TextView label = new TextView(this);
        label.setText("المؤذن");
        label.setTextColor(ResourcesCompat.getColor(getResources(), R.color.cream, null));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        row.addView(label);

        value.setTextColor(ResourcesCompat.getColor(getResources(), R.color.gold_bright, null));
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        value.setGravity(Gravity.END);
        value.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(value);
        refresh.run();

        row.setOnClickListener(v -> showMuezzinPicker(refresh));
        box.addView(row);
    }

    /**
     * The muezzin list: a row per recording with a play control to hear it and a download
     * control to keep it. A tap on the row itself chooses that muezzin.
     */
    private void showMuezzinPicker(final Runnable refresh) {
        final BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheet = LayoutInflater.from(this).inflate(R.layout.dialog_reciters, null);
        dialog.setContentView(sheet);
        ((TextView) sheet.findViewById(R.id.reciter_title)).setText("المؤذن");
        sheet.findViewById(R.id.reciter_subtitle).setVisibility(View.GONE);
        final LinearLayout list = sheet.findViewById(R.id.reciter_list);

        int screen = getResources().getDisplayMetrics().heightPixels;
        View scroll = (View) list.getParent();
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(screen * 0.62f)));

        dialog.setOnShowListener(d -> {
            View bottomSheet = dialog.findViewById(
                    com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(bottomSheet);
                behavior.setDraggable(false);
                behavior.setSkipCollapsed(true);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                bottomSheet.getLayoutParams().height =
                        Math.round(getResources().getDisplayMetrics().heightPixels * 0.72f);
            }
        });
        dialog.setOnDismissListener(d -> stopAdhanPreview());
        renderAdhanList(list, refresh, dialog);
        dialog.show();
    }

    /** Rebuilds the list from the current state of the phone. */
    private void renderAdhanList(final LinearLayout list, final Runnable refresh,
                                 final BottomSheetDialog dialog) {
        list.removeAllViews();
        adhanProgressLabels.clear();
        adhanProgressBars.clear();
        float density = getResources().getDisplayMetrics().density;
        int ink = ResourcesCompat.getColor(getResources(), R.color.ink, null);
        int muted = ResourcesCompat.getColor(getResources(), R.color.muted, null);
        int green = ResourcesCompat.getColor(getResources(), R.color.green_dark, null);
        AdhanSource chosen = AdhanPrefs.recordingFor(this, PrayerTimes.DHUHR);

        for (final AdhanSource source : AdhanSource.all(this)) {
            final boolean selected = chosen != null && chosen.key.equals(source.key);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Math.round(4 * density), Math.round(8 * density),
                    Math.round(4 * density), Math.round(8 * density));
            row.setBackgroundColor(ResourcesCompat.getColor(getResources(),
                    selected ? R.color.paper : R.color.paper, null));

            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView name = new TextView(this);
            name.setText(selected ? "✓ " + source.name : source.name);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            name.setTextColor(selected ? green : ink);
            if (selected) {
                name.setTypeface(Typeface.DEFAULT_BOLD);
            }
            column.addView(name);
            TextView meta = new TextView(this);
            meta.setText(adhanMeta(source));
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            meta.setTextColor(muted);
            column.addView(meta);
            row.addView(column);

            // listen: streams it when it has not been downloaded, plays the copy when it has
            final ImageView play = new ImageView(this);
            play.setImageResource(R.drawable.ic_play);
            play.setColorFilter(green);
            play.setPadding(Math.round(10 * density), Math.round(10 * density),
                    Math.round(10 * density), Math.round(10 * density));
            play.setLayoutParams(new LinearLayout.LayoutParams(Math.round(44 * density),
                    Math.round(44 * density)));
            play.setOnClickListener(v -> {
                if (adhanPlayingKey != null && adhanPlayingKey.equals(source.key)) {
                    stopAdhanPreview();
                    play.setImageResource(R.drawable.ic_play);
                } else {
                    previewAdhanSource(source, play);
                }
            });
            row.addView(play);

            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setVisibility(View.GONE);
            LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                    Math.round(56 * density), Math.round(6 * density));
            barParams.setMarginEnd(Math.round(6 * density));
            bar.setLayoutParams(barParams);
            row.addView(bar);

            // download, then delete
            final ImageView action = new ImageView(this);
            action.setPadding(Math.round(10 * density), Math.round(10 * density),
                    Math.round(10 * density), Math.round(10 * density));
            action.setLayoutParams(new LinearLayout.LayoutParams(Math.round(44 * density),
                    Math.round(44 * density)));
            if (source.rawRes != 0) {
                // the adhan that ships with the app: listen only, nothing to fetch or remove
                action.setVisibility(View.INVISIBLE);
            } else if (source.downloadable()) {
                action.setImageResource(R.drawable.ic_adhan_download);
                action.setColorFilter(muted);
                action.setOnClickListener(v -> startAdhanDownload(source, list, refresh, dialog));
            } else if (source.key.startsWith("user:")) {
                action.setImageResource(R.drawable.ic_adhan_download);
                action.setColorFilter(muted);
                action.setVisibility(View.INVISIBLE);
            } else {
                action.setImageResource(R.drawable.ic_adhan_delete);
                action.setColorFilter(muted);
                action.setOnClickListener(v -> {
                    stopAdhanPreview();
                    if (source.file != null && source.file.delete()) {
                        toast("حُذف " + source.name);
                    } else {
                        toast("تعذّر حذف الملف");
                    }
                    renderAdhanList(list, refresh, dialog);
                });
            }
            row.addView(action);
            adhanProgressLabels.put(source.key, action);
            adhanProgressBars.put(source.key, bar);

            row.setOnClickListener(v -> {
                if (source.ready()) {
                    AdhanPrefs.setRecording(MainActivity.this, PrayerTimes.DHUHR, source.key);
                    AdhanScheduler.reschedule(MainActivity.this);
                    refresh.run();
                    stopAdhanPreview();
                    dialog.dismiss();
                } else if (source.downloadable()) {
                    startAdhanDownload(source, list, refresh, dialog);
                }
            });
            list.addView(row);
        }

        TextView note = new TextView(this);
        note.setText("وملفاتك الخاصة تظهر في آخر القائمة");
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        note.setTextColor(muted);
        note.setPadding(0, Math.round(10 * density), 0, 0);
        list.addView(note);
    }

    /** The second line of a row: how long it is, how big, and whether it is on the phone. */
    private String adhanMeta(AdhanSource source) {
        StringBuilder text = new StringBuilder();
        if (source.seconds > 0) {
            text.append(clockText(source.seconds));
        }
        if (source.bytes > 0) {
            if (text.length() > 0) {
                text.append(" · ");
            }
            text.append(sizeText(source.bytes));
        }
        String state;
        if (source.rawRes != 0) {
            state = "الافتراضي، يعمل بلا تحميل";
        } else if (source.ready() && source.key.startsWith("user:")) {
            state = "ملف على الجهاز";
        } else if (source.ready()) {
            state = "منزَّل";
        } else {
            state = "غير منزَّل";
        }
        if (text.length() > 0) {
            text.append(" · ");
        }
        return text.append(state).toString();
    }

    private String clockText(int seconds) {
        int minutes = seconds / 60;
        int rest = seconds % 60;
        return arabic(minutes) + ":" + (rest < 10 ? "٠" + arabic(rest) : arabic(rest));
    }

    private void startAdhanDownload(final AdhanSource source, final LinearLayout list,
                                    final Runnable refresh, final BottomSheetDialog dialog) {
        if (adhanDownloads.containsKey(source.key)) {
            return;
        }
        ProgressBar bar = adhanProgressBars.get(source.key);
        ImageView label = adhanProgressLabels.get(source.key);
        if (bar != null) {
            bar.setVisibility(View.VISIBLE);
            bar.setProgress(0);
        }
        if (label != null) {
            label.setOnClickListener(null);
            label.setAlpha(0.4f);
        }
        AdhanDownload download = new AdhanDownload(source, list, refresh, dialog);
        adhanDownloads.put(source.key, download);
        download.start();
    }

    /** Fetches one recording once, keeps it, and leaves it selectable afterwards. */
    private class AdhanDownload extends Thread {

        private final AdhanSource source;
        private final LinearLayout list;
        private final Runnable refresh;
        private final BottomSheetDialog dialog;

        AdhanDownload(AdhanSource source, LinearLayout list, Runnable refresh,
                      BottomSheetDialog dialog) {
            super("adhan-download");
            this.source = source;
            this.list = list;
            this.refresh = refresh;
            this.dialog = dialog;
        }

        @Override
        public void run() {
            File target = source.file;
            if (target == null) {
                finish(false, "لا مكان للحفظ");
                return;
            }
            File dir = target.getParentFile();
            if (dir != null && !dir.exists() && !dir.mkdirs()) {
                finish(false, "تعذّر إنشاء مجلد التنزيل");
                return;
            }
            File temp = new File(dir, target.getName() + ".part");
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(source.url).openConnection();
                connection.setInstanceFollowRedirects(true);
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(30000);
                connection.setRequestProperty("User-Agent", "Athr/1.0");
                int code = connection.getResponseCode();
                if (code != 200 && code != 206) {
                    throw new IOException("HTTP " + code);
                }
                long total = source.bytes > 0 ? source.bytes : connection.getContentLength();
                try (InputStream in = connection.getInputStream();
                     OutputStream out = new FileOutputStream(temp)) {
                    byte[] buffer = new byte[16384];
                    long done = 0;
                    long lastPost = 0;
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                        done += read;
                        long now = System.currentTimeMillis();
                        if (now - lastPost > 300) {
                            lastPost = now;
                            progress(done, total);
                        }
                    }
                }
                if (target.length() > 0 && !target.delete()) {
                    throw new IOException("تعذّر استبدال الملف");
                }
                if (!temp.renameTo(target)) {
                    throw new IOException("تعذّر حفظ الملف");
                }
                finish(true, null);
            } catch (Exception e) {
                Log.d(TAG, "adhan download " + source.key + ": " + e);
                temp.delete();
                finish(false, "تعذّر تنزيل " + source.name);
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }

        private void progress(long done, long total) {
            int percent = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
            runOnUiThread(() -> {
                ProgressBar bar = adhanProgressBars.get(source.key);
                if (bar != null) {
                    bar.setProgress(percent);
                }
            });
        }

        private void finish(boolean complete, String message) {
            runOnUiThread(() -> {
                adhanDownloads.remove(source.key);
                if (message != null) {
                    toast(message);
                }
                if (complete) {
                    toast("تم تنزيل " + source.name);
                    AdhanPrefs.setRecording(MainActivity.this, PrayerTimes.DHUHR, source.key);
                    AdhanScheduler.reschedule(MainActivity.this);
                    refresh.run();
                }
                if (dialog.isShowing()) {
                    renderAdhanList(list, refresh, dialog);
                }
            });
        }
    }

    /** Plays one source: the file on the phone, or the stream when it has not been saved. */
    private void previewAdhanSource(AdhanSource source, ImageView play) {
        stopAdhanPreview();
        try {
            adhanPreview = new MediaPlayer();
            adhanPreview.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            if (source.ready()) {
                AdhanSource.applyTo(adhanPreview, this, source);
            } else if (source.url != null && !source.url.isEmpty()) {
                adhanPreview.setDataSource(source.url);
            } else {
                toast("لا يمكن تشغيل هذا الملف");
                stopAdhanPreview();
                return;
            }
            adhanPlayingKey = source.key;
            play.setImageResource(R.drawable.ic_pause);
            adhanPreview.setOnCompletionListener(mp -> {
                stopAdhanPreview();
                play.setImageResource(R.drawable.ic_play);
            });
            adhanPreview.setOnErrorListener((mp, what, extra) -> {
                toast("تعذّر تشغيل التسجيل");
                stopAdhanPreview();
                play.setImageResource(R.drawable.ic_play);
                return true;
            });
            adhanPreview.prepareAsync();
            adhanPreview.setOnPreparedListener(MediaPlayer::start);
        } catch (Throwable ignored) {
            toast("تعذّر تشغيل التسجيل");
            stopAdhanPreview();
            play.setImageResource(R.drawable.ic_play);
        }
    }

    private void previewAdhan(int prayer) {
        AdhanSource source = AdhanPrefs.recordingFor(this, prayer);
        if (source == null) {
            toast("لا يوجد تسجيل بعد");
            return;
        }
        previewAdhanSource(source, new ImageView(this));
    }

    private void stopAdhanPreview() {
        adhanPlayingKey = null;
        if (adhanPreview != null) {
            try {
                adhanPreview.stop();
            } catch (Throwable ignored) {
                // already finished
            }
            adhanPreview.release();
            adhanPreview = null;
        }
    }

    private void addTile(GridLayout grid, int icon, String label, Runnable action) {
        View tile = LayoutInflater.from(this).inflate(R.layout.item_tile, grid, false);
        ImageView image = tile.findViewById(R.id.tile_icon);
        image.setImageResource(icon);
        image.setColorFilter(ResourcesCompat.getColor(getResources(), R.color.gold_bright, null));
        ((TextView) tile.findViewById(R.id.tile_label)).setText(label);
        tile.setOnClickListener(v -> action.run());
        grid.addView(tile);
    }

    private void showSuraList() {
        exitFullScreen();
        View view = inflate(R.layout.screen_list);
        ((TextView) view.findViewById(R.id.list_title)).setText("المصحف");
        view.findViewById(R.id.list_back).setOnClickListener(v -> showHome());

        List<Row> rows = new ArrayList<>();
        for (Sura s : db.suras()) {
            Row row = new Row();
            row.number = arabic(s.id);
            row.title = s.nameAr;
            row.meta = (s.revelation.equals("makki") ? "مكية" : "مدنية") + " · " + arabic(s.ayahCount) + " آية";
            row.side = "";
            row.action = () -> openAyah(db.ayah(s.id, 1));
            rows.add(row);
        }
        bindRows(view, rows);
        setScreen(view);
        checkNavItem(R.id.nav_mushaf);
    }

    private void showBookmarks() {
        exitFullScreen();
        View view = inflate(R.layout.screen_list);
        ((TextView) view.findViewById(R.id.list_title)).setText("العلامات");
        view.findViewById(R.id.list_back).setOnClickListener(v -> showHome());

        List<Row> rows = new ArrayList<>();
        for (Bookmark b : db.bookmarks()) {
            Row row = new Row();
            row.number = arabic(b.ayah);
            row.title = "سورة " + b.suraName;
            row.meta = "الآية " + arabic(b.ayah);
            row.side = "";
            row.action = () -> openAyah(db.ayah(b.sura, b.ayah));
            rows.add(row);
        }
        bindRows(view, rows);
        setScreen(view);
        checkNavItem(R.id.nav_bookmarks);
    }

    private void bindRows(View view, List<Row> rows) {
        RecyclerView recycler = view.findViewById(R.id.list_recycler);
        TextView empty = view.findViewById(R.id.list_empty);
        recycler.setLayoutManager(new LinearLayoutManager(this));
        recycler.addItemDecoration(new DividerItemDecoration(this, DividerItemDecoration.VERTICAL));
        recycler.setAdapter(new RowAdapter(rows, db));
        empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void openAyah(Ayah ayah) {
        int sura = ayah != null ? ayah.sura : 1;
        int target = ayah != null ? ayah.ayah : 1;
        showReader(sura, target);
        checkNavItem(R.id.nav_mushaf);
    }

    private void showReader(int sura, int targetAyah) {
        Ayah ayah = db.ayah(sura, targetAyah);
        showPage(ayah != null ? ayah.page : 1);
    }

    // ------------------------------------------------------------ page mode

    private void showPage(int page) {
        if (page < 1) {
            page = 1;
        }
        if (page > 604) {
            page = 604;
        }
        currentPage = page;
        lastSavedPage = -1;
        enterFullScreen();

        View view = inflate(R.layout.screen_reader);
        // The page is the screen: no app header, no app footer. The only header and
        // footer are the ones printed inside the page itself.
        view.findViewById(R.id.reader_header).setVisibility(View.GONE);
        view.findViewById(R.id.reader_bottom).setVisibility(View.GONE);
        View legend = view.findViewById(R.id.legend_row);
        if (legend != null && legend.getParent() instanceof View) {
            ((View) legend.getParent()).setVisibility(View.GONE);
        }

        RecyclerView list = view.findViewById(R.id.ayah_list);
        readerList = list;
        readerRefreshPending = false;
        final LinearLayoutManager manager = new ReaderLayoutManager(this);
        list.setLayoutManager(manager);
        PageAdapter adapter = new PageAdapter(db, tajweedColors, quranTypeface, this, list, tasmee3);
        adapter.setLayerCenterPage(page);
        list.setAdapter(adapter);
        readerAdapter = adapter;
        adapter.restorePlaying(playingSura, playingAyah);

        // the pill lives in the activity now; only the reader's own footer is read here
        recitationFooter = view.findViewById(R.id.reader_bottom);
        // memorisation: a toggle in the page header's empty centre, and the reveal bar
        View tasmeeToggle = view.findViewById(R.id.tasmee3_toggle);
        tasmee3Bar = view.findViewById(R.id.tasmee3_bar);
        tasmee3ToggleLabel = view.findViewById(R.id.tasmee3_toggle_label);
        tasmeeToggle.setOnClickListener(v -> toggleTasmee3());
        // the pill belongs to the page's own header row (juz on one side, sura on the other,
        // nothing in between), which starts below the reader's chrome header and its 14dp
        // padding, so it is placed against that header's measured height rather than guessed
        final View chromeHeader = view.findViewById(R.id.reader_header);
        final View pill = tasmeeToggle;
        pill.post(() -> {
            if (chromeHeader == null || !(pill.getLayoutParams()
                    instanceof FrameLayout.LayoutParams)) {
                return;
            }
            int top = chromeHeader.getHeight()
                    + Math.round(9 * getResources().getDisplayMetrics().density);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pill.getLayoutParams();
            lp.topMargin = top;
            pill.setLayoutParams(lp);
            Log.d(TAG, "TSM toggle header=" + chromeHeader.getHeight() + " top=" + top);
        });
        view.findViewById(R.id.tasmee3_next_ayah).setOnClickListener(v -> tasmee3NextAyah());
        view.findViewById(R.id.tasmee3_next_word).setOnClickListener(v -> tasmee3NextWord());
        applyTasmee3Chrome();
        Log.d(TAG, "reader screen=" + System.identityHashCode(view)
                + " adapter=" + System.identityHashCode(adapter)
                + " list=" + System.identityHashCode(list)
                + " listAdapter=" + System.identityHashCode(list.getAdapter()));
        final PagerSnapHelper snap = new PagerSnapHelper();
        snap.attachToRecyclerView(list);

        // Scroll only once the pager has measured: an earlier call is overridden by
        // the snap helper and lands on a neighbour, which is the off-by-one he saw.
        final int target = page - 1;
        list.post(() -> manager.scrollToPositionWithOffset(target, 0));
        Log.d(TAG, "showPage page=" + page + " adapterPosition=" + target);

        final GestureDetector detector = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(MotionEvent event) {
                        return true;
                    }

                    @Override
                    public boolean onSingleTapUp(MotionEvent event) {
                        return handleReaderTap(list, event.getX(), event.getY());
                    }

                    @Override
                    public void onLongPress(MotionEvent event) {
                        // a word gloss, never the ayah sheet: the detector does not report
                        // a single tap for a gesture it already reported as a long press
                        Log.d(TAG, "long-press fired at " + event.getX() + "," + event.getY());
                        handleReaderLongPress(list, event.getX(), event.getY());
                    }
                });
        // Returning false keeps the pager's own scrolling; the detector still sees
        // every event because the RecyclerView is the touch target.
        list.setOnTouchListener((v, event) -> {
            detector.onTouchEvent(event);
            return false;
        });

        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    View snapped = snap.findSnapView(manager);
                    if (snapped != null) {
                        int shown = manager.getPosition(snapped) + 1;
                        Log.d(TAG, "settled on page " + shown);
                        if (shown != currentPage) {
                            currentPage = shown;
                            adapter.setLayerCenterPage(shown);
                            savePage(shown);
                        }
                    }
                    if (readerRefreshPending) {
                        scheduleReaderRefresh();
                    }
                }
            }
        });

        savePage(page);
        setScreen(view);
        // after setScreen, so the pill is refreshed on the reader that is actually attached
        updateRecitationBar();
    }

    /**
     * Resolves a tap to the ayah under the finger: which page is on screen, which
     * line of that page was hit, and which ayah covers the character offset.
     */
    /**
     * A layout of this row at the width the row is actually drawn at.
     *
     * The pager measures its items with an unspecified width, and a TextView measured
     * that way falls back to its VERY_WIDE constant, so the Layout it keeps can be a
     * thousand times wider than the row (the log showed layoutW=1048576 against a row of
     * 1030). Hit testing against that layout puts the text nowhere near the finger.
     * Building the layout here, at the row's own content width and with the row's own
     * paint including its letter spacing, puts every coordinate in the space the press
     * is measured in, and RTL is set explicitly so the first word sits at the right edge.
     */
    private static Layout hitLayout(TextView row) {
        CharSequence text = row.getText();
        int width = row.getWidth() - row.getTotalPaddingLeft() - row.getTotalPaddingRight();
        if (text == null || text.length() == 0 || width <= 0) {
            return row.getLayout();
        }
        TextPaint paint = new TextPaint(row.getPaint());
        paint.setLetterSpacing(row.getLetterSpacing());
        return StaticLayout.Builder
                .obtain(text, 0, text.length(), paint, width)
                .setIncludePad(false)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setTextDirection(android.text.TextDirectionHeuristics.RTL)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build();
    }

    /**
     * A long press resolves to one word and asks the database for its gloss. Nothing is
     * shown when the word has none, and nothing is borrowed from a tafsir.
     */
    private boolean handleReaderLongPress(RecyclerView list, float x, float y) {
        View item = list.findChildViewUnder(x, y);
        if (item == null) {
            Log.d(TAG, "long-press: no page under " + x + "," + y);
            return false;
        }
        View container = item.findViewById(R.id.page_lines);
        if (!(container instanceof LinearLayout)) {
            return false;
        }
        LinearLayout lines = (LinearLayout) container;
        int[] listLocation = new int[2];
        list.getLocationOnScreen(listLocation);
        for (int i = 0; i < lines.getChildCount(); i++) {
            View child = lines.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            int[] childLocation = new int[2];
            child.getLocationOnScreen(childLocation);
            int top = childLocation[1] - listLocation[1];
            if (y < top || y > top + child.getHeight()) {
                continue;
            }
            if (!(child instanceof TextView) || !(child.getTag() instanceof PageAdapter.VH.Line)) {
                Log.d(TAG, "long-press: line " + i + " carries no line tag");
                return false;
            }
            TextView row = (TextView) child;
            PageAdapter.VH.Line line = (PageAdapter.VH.Line) child.getTag();
            Layout layout = hitLayout(row);
            if (layout == null || line.words == null || line.words.length == 0) {
                Log.d(TAG, "long-press: line " + i + " has no word spans (layout="
                        + (layout != null) + ", words=" + (line.words == null ? -1 : line.words.length) + ")");
                return false;
            }
            // The press, in the same horizontal space the Layout draws in: the row's own
            // left edge is where the text starts, so both the row offset in the list and
            // the row's own padding have to come off the x the gesture reported.
            float pressX = x - (childLocation[0] - listLocation[0]) - row.getTotalPaddingLeft();
            int length = layout.getText() == null ? 0 : layout.getText().length();
            int offset = layout.getOffsetForHorizontal(0,
                    Math.max(0f, Math.min(pressX, Math.max(0f, layout.getWidth() - 1))));
            StringBuilder first = new StringBuilder();
            for (int k = 0; k < Math.min(3, line.words.length); k++) {
                int[] word = line.words[k];
                if (k > 0) {
                    first.append(' ');
                }
                first.append(word[0]).append("..").append(word[1])
                        .append("@").append(layout.getPrimaryHorizontal(word[0]))
                        .append("..").append(layout.getPrimaryHorizontal(
                                Math.min(word[1] + 1, length)));
            }
            Log.d(TAG, "long-press: line " + i + " len=" + length + " words=" + line.words.length
                    + " offset=" + offset + " firstSpans=" + first
                    + " pressX=" + pressX + " rowW=" + row.getWidth()
                    + " hitW=" + layout.getWidth()
                    + " viewLayoutW=" + (row.getLayout() == null ? -1 : row.getLayout().getWidth())
                    + " lineLeft=" + layout.getLineLeft(0) + " lineW=" + layout.getLineWidth(0)
                    + " padL=" + row.getTotalPaddingLeft()
                    + " rowX=" + childLocation[0] + " listX=" + listLocation[0]);

            // The character offset is the reliable signal now that the layout is built at
            // the row's own width: it tracks the finger. A press on the space between two
            // words takes the nearer of the two.
            int[] hit = null;
            int nearest = Integer.MAX_VALUE;
            for (int[] word : line.words) {
                if (offset >= word[0] && offset <= word[1]) {
                    hit = word;
                    nearest = 0;
                    break;
                }
                int distance = offset < word[0] ? word[0] - offset : offset - word[1];
                if (distance < nearest) {
                    nearest = distance;
                    hit = word;
                }
            }
            if (hit == null) {
                Log.d(TAG, "long-press: no word span on this line");
                return false;
            }
            Log.d(TAG, "long-press: word " + hit[4] + " of " + hit[2] + ":" + hit[3]
                    + " span=" + hit[0] + ".." + hit[1] + " offBy=" + nearest);
            WordMeaning meaning = db.wordMeaning(hit[2], hit[3], hit[4]);
            Log.d(TAG, "long-press: gloss "
                    + (meaning == null ? "none" : "book " + meaning.bookId));
            if (meaning == null) {
                // no gloss for this word: show nothing at all
                return true;
            }
            showWordMeaning(list, row, childLocation, pressX, meaning);
            return true;
        }
        return false;
    }

    /**
     * The gloss, in a small box above the pressed word, kept inside the screen edges. If
     * there is no room above, it opens below the word instead.
     */
    private void showWordMeaning(RecyclerView list, TextView row, int[] rowOnScreen,
                                 float pressX, WordMeaning meaning) {
        View box = LayoutInflater.from(this).inflate(R.layout.popup_word_meaning, null);
        ((TextView) box.findViewById(R.id.meaning_text)).setText(meaning.meaning);
        ((TextView) box.findViewById(R.id.meaning_book)).setText(meaning.bookName);

        DisplayMetrics metrics = getResources().getDisplayMetrics();
        float density = metrics.density;
        int margin = Math.round(12 * density);
        int gap = Math.round(8 * density);
        int maxWidth = metrics.widthPixels - margin * 2;
        box.measure(View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int width = Math.min(box.getMeasuredWidth(), maxWidth);
        int height = box.getMeasuredHeight();

        // anchored on the pressed point: the press is inside the word by construction, so
        // this needs no horizontal measurement of the word, which an RTL layout reports in
        // its own direction
        int wordCenter = rowOnScreen[0] + row.getTotalPaddingLeft() + Math.round(pressX);
        int wordLeft = wordCenter;
        int wordRight = wordCenter;
        int wordTop = rowOnScreen[1];
        int wordBottom = wordTop + row.getHeight();

        int popupX = (wordLeft + wordRight) / 2 - width / 2;
        popupX = Math.max(margin, Math.min(popupX, metrics.widthPixels - width - margin));
        int popupY = wordTop - height - gap;
        if (popupY < margin) {
            popupY = wordBottom + gap;
        }

        PopupWindow popup = new PopupWindow(box, width, height);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(6 * density);
        popup.showAtLocation(list, Gravity.NO_GRAVITY, popupX, popupY);
    }

    private boolean handleReaderTap(RecyclerView list, float x, float y) {
        View item = list.findChildViewUnder(x, y);
        if (item == null) {
            Log.d(TAG, "tap: no page under " + x + "," + y);
            return false;
        }
        View container = item.findViewById(R.id.page_lines);
        if (!(container instanceof LinearLayout)) {
            Log.d(TAG, "tap: page has no lines container");
            return false;
        }
        LinearLayout lines = (LinearLayout) container;
        int[] listLocation = new int[2];
        list.getLocationOnScreen(listLocation);
        for (int i = 0; i < lines.getChildCount(); i++) {
            View child = lines.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            int[] childLocation = new int[2];
            child.getLocationOnScreen(childLocation);
            int top = childLocation[1] - listLocation[1];
            if (y < top || y > top + child.getHeight()) {
                continue;
            }
            Object tag = child.getTag();
            if (!(tag instanceof PageAdapter.VH.Line)) {
                Log.d(TAG, "tap: line " + i + " carries no ayah ranges");
                return false;
            }
            int[][] ranges = ((PageAdapter.VH.Line) tag).ranges;
            if (!(child instanceof TextView)) {
                return false;
            }
            TextView row = (TextView) child;
            Layout layout = hitLayout(row);
            if (layout == null || ranges.length == 0) {
                Log.d(TAG, "tap: line " + i + " has no layout or no ranges");
                return false;
            }
            float localX = x - (childLocation[0] - listLocation[0])
                    - row.getTotalPaddingLeft();
            localX = Math.max(0f, Math.min(localX, Math.max(0, layout.getWidth() - 1)));
            int offset = layout.getOffsetForHorizontal(0, localX);
            Log.d(TAG, "tap: line " + i + " localX=" + localX + " offset=" + offset
                    + " ranges=" + ranges.length);
            for (int[] range : ranges) {
                if (offset >= range[0] && offset <= range[1]) {
                    Log.d(TAG, "tap: ayah " + range[2] + ":" + range[3]);
                    showAyahActions(range[2], range[3]);
                    return true;
                }
            }
            // a tap in the gap between two ayahs still opens the nearer one
            int best = -1;
            int bestDistance = Integer.MAX_VALUE;
            for (int k = 0; k < ranges.length; k++) {
                int distance = Math.min(Math.abs(offset - ranges[k][0]),
                        Math.abs(offset - ranges[k][1]));
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = k;
                }
            }
            if (best >= 0) {
                Log.d(TAG, "tap: nearest ayah " + ranges[best][2] + ":" + ranges[best][3]);
                showAyahActions(ranges[best][2], ranges[best][3]);
                return true;
            }
            return false;
        }
        Log.d(TAG, "tap: no line at y=" + y);
        return false;
    }

    private void savePage(int page) {
        if (page == lastSavedPage) {
            return;
        }
        lastSavedPage = page;
        Ayah first = db.firstAyahOfPage(page);
        if (first != null) {
            saveTrackPosition(activeReadingTrack, first.sura, first.ayah, page);
        }
    }

    /** The ayah under the finger, with its own actions. */
    @Override
    public void onAyahTapped(int sura, int ayah) {
        showAyahActions(sura, ayah);
    }

    @Override
    public void onPageNavigate(int page) {
        if (page < 1 || page > 604) {
            return;
        }
        showPage(page);
    }

    /**
     * Lists only the rules that actually occur in this ayah, in the order they
     * first appear, each as a dot in the exact colour the letters use. The block
     * stays hidden when the ayah carries no coloured rule.
     */
    private void buildAyahLegend(LinearLayout legend, String packed) {
        if (legend == null) {
            return;
        }
        legend.removeAllViews();
        List<Integer> order = new ArrayList<>();
        if (packed != null && !packed.isEmpty()) {
            for (String segment : packed.split(";")) {
                String[] fields = segment.split(",");
                if (fields.length != 3) {
                    continue;
                }
                int classId;
                try {
                    classId = Integer.parseInt(fields[2]);
                } catch (NumberFormatException bad) {
                    continue;
                }
                if (!order.contains(classId)) {
                    order.add(classId);
                }
            }
        }
        View window = legend.getParent() instanceof View ? (View) legend.getParent() : legend;
        if (order.isEmpty()) {
            window.setVisibility(View.GONE);
            return;
        }
        window.setVisibility(View.VISIBLE);
        legend.setVisibility(View.VISIBLE);

        float density = getResources().getDisplayMetrics().density;
        int rowGap = Math.round(2 * density);
        int columnGap = Math.round(10 * density);
        int chipHeight = 0;
        int columns = 0;
        LinearLayout column = null;
        int inColumn = 0;
        for (Integer classId : order) {
            TajweedClass item = null;
            for (TajweedClass candidate : tajweedClasses) {
                if (candidate.id == classId) {
                    item = candidate;
                    break;
                }
            }
            if (item == null) {
                continue;
            }
            // Two chips per column: the window stays two rows high and the extra rules
            // sit in further columns off-screen, so the strip scrolls sideways.
            if (column == null || inColumn == 2) {
                column = new LinearLayout(this);
                column.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams columnParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (legend.getChildCount() > 0) {
                    columnParams.setMarginStart(columnGap);
                }
                column.setLayoutParams(columnParams);
                legend.addView(column);
                columns++;
                inColumn = 0;
            }
            LinearLayout chip = new LinearLayout(this);
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (inColumn > 0) {
                chipParams.topMargin = rowGap;
            }
            chip.setLayoutParams(chipParams);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(android.view.Gravity.CENTER_VERTICAL);

            View dot = new View(this);
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(
                    Math.round(9 * density), Math.round(9 * density));
            dot.setLayoutParams(dotParams);
            dot.setBackgroundResource(R.drawable.bg_sura_number);
            Integer color = tajweedColors.get(classId);
            if (color != null) {
                dot.getBackground().setTint(color);
            }
            chip.addView(dot);

            TextView label = new TextView(this);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelParams.setMargins(Math.round(6 * density), 0, 0, 0);
            label.setLayoutParams(labelParams);
            label.setText(item.nameAr);
            label.setTextSize(11f);
            label.setTextColor(androidx.core.content.res.ResourcesCompat.getColor(
                    getResources(), R.color.muted, null));
            chip.addView(label);

            column.addView(chip);
            if (chipHeight == 0) {
                chip.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                chipHeight = chip.getMeasuredHeight();
            }
            inColumn++;
        }

        // At most two chip rows are visible; the rest scrolls sideways. The height comes
        // from the chip that was just measured, never from a fixed dp value, and a single
        // rule keeps a single row of height instead of a half-empty box.
        if (chipHeight > 0) {
            int rows = Math.min(columns, 2);
            ViewGroup.LayoutParams params = window.getLayoutParams();
            params.height = chipHeight * rows + rowGap * Math.max(0, rows - 1);
            window.setLayoutParams(params);
        }
        // The first chip starts at the right edge and the strip grows leftwards.
        window.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        legend.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    }

    private void showAyahActions(int sura, int ayah) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_ayah_actions, null);
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(view);

        Ayah row = db.ayah(sura, ayah);
        ((TextView) view.findViewById(R.id.action_ref))
                .setText("سورة " + db.suraName(sura) + " · الآية " + arabic(ayah));
        TextView preview = view.findViewById(R.id.action_text);
        preview.setTypeface(quranTypeface);
        if (row != null) {
            preview.setText(Tajweed.colorize(row.text, row.tajweed, tajweedColors));
        }

        buildAyahLegend(view.findViewById(R.id.action_legend),
                row != null ? row.tajweed : "");

        // أسباب النزول: only shown when this ayah actually has a report
        final List<Asbab> asbab = db.asbab(sura, ayah);
        TextView asbabAction = view.findViewById(R.id.action_asbab);
        if (asbab.isEmpty()) {
            asbabAction.setVisibility(View.GONE);
        } else {
            asbabAction.setVisibility(View.VISIBLE);
            asbabAction.setOnClickListener(v -> {
                dialog.dismiss();
                showAsbab(sura, ayah, asbab);
            });
        }

        view.findViewById(R.id.action_tafsir).setOnClickListener(v -> {
            dialog.dismiss();
            showTafsir(sura, ayah);
        });
        view.findViewById(R.id.action_listen).setOnClickListener(v -> {
            dialog.dismiss();
            showReciterPicker(sura, ayah);
        });
        view.findViewById(R.id.action_save).setOnClickListener(v -> {
            boolean saved = db.toggleBookmark(sura, ayah, 0);
            dialog.dismiss();
            toast(saved ? "حُفظت الآية في العلامات" : "أُزيلت الآية من العلامات");
            refreshReaderPage(true);
        });
        view.findViewById(R.id.action_mark).setOnClickListener(v -> {
            boolean marked = db.toggleBookmark(sura, ayah, 1);
            dialog.dismiss();
            toast(marked ? "أُضيفت علامة للمراجعة" : "أُزيلت علامة المراجعة");
            // the mark draws the same ribbon as a save, so it has to repaint the page too
            refreshReaderPage(true);
        });
        view.findViewById(R.id.action_copy).setOnClickListener(v -> {
            dialog.dismiss();
            if (row != null) {
                onCopy(row);
            }
        });
        view.findViewById(R.id.action_share).setOnClickListener(v -> {
            dialog.dismiss();
            if (row != null) {
                onShare(row);
            }
        });
        dialog.show();
    }

    private void buildLegend(LinearLayout legend) {
        legend.removeAllViews();
        for (TajweedClass c : tajweedClasses) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(android.view.Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, 0, dp(14), 0);
            item.setLayoutParams(params);

            View dot = new View(this);
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(10), dp(10));
            dot.setLayoutParams(dotParams);
            dot.setBackgroundResource(R.drawable.bg_sura_number);
            Integer color = tajweedColors.get(c.id);
            if (color != null) {
                dot.getBackground().setTint(color);
            }
            item.addView(dot);

            TextView label = new TextView(this);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelParams.setMargins(dp(6), 0, 0, 0);
            label.setLayoutParams(labelParams);
            label.setText(c.nameAr);
            label.setTextSize(11f);
            label.setTextColor(ResourcesCompat.getColor(getResources(), R.color.muted, null));
            item.addView(label);

            legend.addView(item);
        }
    }

    // ---------------------------------------------------------------- tafsir

    /**
     * The occasions of revelation for one ayah, every report the database holds for it,
     * each under the name of the book that reports it. These are long passages with
     * sanads, so the body scrolls and is never cut: the sheet is capped at a share of
     * the screen height and everything beyond it is reached by scrolling.
     */
    private void showAsbab(int sura, int ayah, List<Asbab> reports) {
        if (reports == null || reports.isEmpty()) {
            return;
        }
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_asbab, null);
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(view);

        ((TextView) view.findViewById(R.id.asbab_ref))
                .setText("سورة " + db.suraName(sura) + " · الآية " + arabic(ayah));

        float density = getResources().getDisplayMetrics().density;
        int ink = androidx.core.content.res.ResourcesCompat.getColor(
                getResources(), R.color.ink, null);
        int green = androidx.core.content.res.ResourcesCompat.getColor(
                getResources(), R.color.green_dark, null);

        LinearLayout body = view.findViewById(R.id.asbab_body);
        for (Asbab report : reports) {
            TextView book = new TextView(this);
            LinearLayout.LayoutParams bookParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (body.getChildCount() > 0) {
                bookParams.topMargin = Math.round(18 * density);
            }
            book.setLayoutParams(bookParams);
            book.setText(report.bookName);
            book.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            book.setTextColor(green);
            book.setTypeface(Typeface.DEFAULT_BOLD);
            body.addView(book);

            TextView text = new TextView(this);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            textParams.topMargin = Math.round(6 * density);
            text.setLayoutParams(textParams);
            text.setText(report.text);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            text.setTextColor(ink);
            // sanads run long; a little extra leading keeps them readable at this size
            text.setLineSpacing(Math.round(6 * density), 1.12f);
            body.addView(text);
        }

        // cap the scrolling body so the title and the drag handle stay on screen
        ScrollView scroll = view.findViewById(R.id.asbab_scroll);
        int width = getResources().getDisplayMetrics().widthPixels - Math.round(32 * density);
        body.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int cap = Math.round(getResources().getDisplayMetrics().heightPixels * 0.62f);
        int floor = Math.round(140 * density);
        ViewGroup.LayoutParams scrollParams = scroll.getLayoutParams();
        scrollParams.height = Math.max(floor, Math.min(body.getMeasuredHeight(), cap));
        scroll.setLayoutParams(scrollParams);

        dialog.setOnShowListener(d -> {
            View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
        });
        dialog.show();
    }

    // ------------------------------------------------------------ recitation

    private String reciterFolder(int index) {
        if (index < 0 || index >= RECITERS.length) {
            return RECITERS[0][1];
        }
        return RECITERS[index][1];
    }

    private String reciterName(int index) {
        if (index < 0 || index >= RECITERS.length) {
            return RECITERS[0][0];
        }
        return RECITERS[index][0];
    }

    /**
     * The reciter he chose, by folder. An older build saved the index into a list that has
     * since been reordered and extended, so a stored integer is read through that list's
     * folders once and then rewritten as a folder string.
     */
    private int savedReciter() {
        Object stored = getSharedPreferences(PREFS, MODE_PRIVATE).getAll().get(PREF_RECITER);
        String folder = null;
        if (stored instanceof String) {
            folder = (String) stored;
        } else if (stored instanceof Integer) {
            int old = (Integer) stored;
            if (old >= 0 && old < LEGACY_RECITER_FOLDERS.length) {
                folder = LEGACY_RECITER_FOLDERS[old];
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(PREF_RECITER, folder == null ? RECITERS[0][1] : folder).apply();
        }
        if (folder != null) {
            for (int i = 0; i < RECITERS.length; i++) {
                if (RECITERS[i][1].equals(folder)) {
                    return i;
                }
            }
        }
        return 0;
    }

    /** The reciter picker, with the last choice preselected. */
    private void showReciterPicker(int sura, int ayah) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_reciters, null);
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(view);

        float density = getResources().getDisplayMetrics().density;
        int ink = androidx.core.content.res.ResourcesCompat.getColor(
                getResources(), R.color.ink, null);
        int green = androidx.core.content.res.ResourcesCompat.getColor(
                getResources(), R.color.green_dark, null);
        LinearLayout list = view.findViewById(R.id.reciter_list);
        int current = savedReciter();
        for (int i = 0; i < RECITERS.length; i++) {
            TextView row = new TextView(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            row.setLayoutParams(params);
            row.setPadding(Math.round(4 * density), Math.round(12 * density),
                    Math.round(4 * density), Math.round(12 * density));
            row.setText(RECITERS[i][0]);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            row.setTextColor(i == current ? green : ink);
            if (i == current) {
                row.setTypeface(Typeface.DEFAULT_BOLD);
            }
            final int index = i;
            row.setOnClickListener(v -> {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString(PREF_RECITER, RECITERS[index][1]).apply();
                dialog.dismiss();
                startRecitation(sura, ayah, index);
            });
            list.addView(row);
        }
        // twenty entries no longer fit on one sheet: open on the chosen one, so reopening the
        // picker shows what is playing now instead of the top of the list
        final View chosen = list.getChildAt(current);
        final ScrollView scroller = list.getParent() instanceof ScrollView
                ? (ScrollView) list.getParent() : null;
        if (chosen != null && scroller != null) {
            final int top = Math.max(0, chosen.getTop() - Math.round(8 * density));
            scroller.post(() -> scroller.smoothScrollTo(0, top));
        }
        dialog.show();
    }

    /** Starts at this ayah and runs to the end of the surah, never into the next one. */
    private void startRecitation(int sura, int ayah, int reciterIndex) {
        Log.d(TAG, "startRecitation sura=" + sura + " ayah=" + ayah + " reciter=" + reciterIndex);
        releaseRecitation();
        Sura info = db.sura(sura);
        lastAyahOfSura = info == null ? ayah : info.ayahCount;
        chosenReciter = reciterIndex;
        playingSura = sura;
        playingAyah = ayah;
        recitationWanted = true;
        // show it from the state, before the player is touched: a prepare that fails must
        // not be the reason the pill never appeared
        updateRecitationBar();
        playCurrentAyah();
    }

    /**
     * One MediaPlayer for the whole session, reset per ayah. Prepared asynchronously, so
     * a slow network never blocks the reader.
     */
    private void playCurrentAyah() {
        if (playingSura == 0) {
            return;
        }
        if (reciter == null) {
            reciter = new MediaPlayer();
            reciter.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            reciter.setOnPreparedListener(player -> {
                if (recitationWanted) {
                    player.start();
                }
                updateRecitationBar();
            });
            reciter.setOnCompletionListener(player -> advanceRecitation());
            reciter.setOnErrorListener((player, what, extra) -> {
                recitationFailed();
                return true;
            });
        } else {
            reciter.reset();
        }
        String url = RECITATION_BASE + reciterFolder(chosenReciter) + "/"
                + String.format(Locale.US, "%03d%03d", playingSura, playingAyah) + ".mp3";
        Log.d(TAG, "recitation: " + url);
        try {
            reciter.setDataSource(url);
            reciter.prepareAsync();
        } catch (Exception e) {
            Log.e(TAG, "recitation could not start: " + url, e);
            recitationFailed();
            return;
        }
        updateRecitationBar();
        highlightPlayingAyah();
    }

    private void advanceRecitation() {
        if (playingAyah < lastAyahOfSura) {
            playingAyah++;
            playCurrentAyah();
        } else {
            toast("انتهت السورة");
            stopRecitation();
        }
    }

    private void recitationFailed() {
        Log.d(TAG, "recitation failed, hiding the pill");
        toast("تعذّر تشغيل التلاوة، تحقّق من الاتصال بالإنترنت");
        stopRecitation();
    }

    private void toggleRecitation() {
        if (reciter == null || playingSura == 0) {
            return;
        }
        try {
            if (reciter.isPlaying()) {
                recitationWanted = false;
                reciter.pause();
            } else {
                recitationWanted = true;
                reciter.start();
            }
        } catch (IllegalStateException ignored) {
            // the player was reset between the tap and here
        }
        updateRecitationBar();
    }

    private void stopRecitation() {
        Log.d(TAG, "stopRecitation");
        recitationWanted = false;
        if (reciter != null) {
            try {
                reciter.stop();
            } catch (IllegalStateException ignored) {
                // already stopped
            }
            try {
                reciter.reset();
            } catch (IllegalStateException ignored) {
                // nothing to reset
            }
        }
        playingSura = 0;
        playingAyah = 0;
        dismissPlayerPill();
        highlightPlayingAyah();
    }

    /** Called when the reader is left and when the activity goes away. */
    private void releaseRecitation() {
        recitationWanted = false;
        if (reciter != null) {
            try {
                reciter.stop();
            } catch (IllegalStateException ignored) {
                // already stopped
            }
            reciter.release();
            reciter = null;
        }
        playingSura = 0;
        playingAyah = 0;
        dismissPlayerPill();
        if (readerAdapter != null) {
            readerAdapter.clearPlaying();
        }
    }

    /**
     * The pill is a PopupWindow, not a view in the layout.
     *
     * As a view it reported itself shown, alpha 1, attached, inside the window and globally
     * visible at 2030..2201 of a 2306-tall decor, and it was never painted, in two different
     * layouts. The word gloss in this same app is a PopupWindow over this same reader and
     * has never failed to draw, so the pill uses that mechanism too: its own window, above
     * the reader, positioned from the display frame.
     */
    private boolean ensurePlayerPill() {
        if (playerPill != null) {
            return true;
        }
        View content = LayoutInflater.from(this).inflate(R.layout.view_player_pill, null);
        recitationBar = content;
        recitationRef = content.findViewById(R.id.player_ref);
        recitationReciter = content.findViewById(R.id.player_reciter);
        recitationToggle = content.findViewById(R.id.player_toggle);
        if (recitationRef == null || recitationToggle == null) {
            Log.d(TAG, "pill popup: its layout is missing views, ref=" + (recitationRef != null)
                    + " toggle=" + (recitationToggle != null));
            return false;
        }
        recitationToggle.setOnClickListener(v -> toggleRecitation());
        View stop = content.findViewById(R.id.player_stop);
        if (stop != null) {
            stop.setOnClickListener(v -> stopRecitation());
        }
        playerPill = new PopupWindow(content,
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        playerPill.setFocusable(false);
        // no outside-touch dismissal: an outside touch is not watched at all, so a tap on
        // the page reaches the page (an ayah sheet opens) and the pill stays for the whole
        // recitation. The window is not focusable, so it is not touch-modal either.
        playerPill.setOutsideTouchable(false);
        playerPill.setTouchable(true);
        playerPill.setBackgroundDrawable(null);
        playerPill.setElevation(8 * getResources().getDisplayMetrics().density);
        Log.d(TAG, "pill popup created content=" + System.identityHashCode(content));
        return true;
    }

    private void showPlayerPill(int offset) {
        // screen_container ends where the bottom navigation begins, so the 38dp is measured
        // from the bottom of the reader area, not from the bottom of the window
        View anchor = findViewById(R.id.screen_container);
        if (anchor == null || anchor.getWindowToken() == null) {
            Log.d(TAG, "pill popup: no window token yet, will retry on attach");
            if (anchor != null) {
                anchor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override
                    public void onViewAttachedToWindow(View v) {
                        v.removeOnAttachStateChangeListener(this);
                        updateRecitationBar();
                    }

                    @Override
                    public void onViewDetachedFromWindow(View v) {
                        // nothing to do
                    }
                });
            }
            return;
        }
        if (playerPill.isShowing()) {
            playerPill.update(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            return;
        }
        // showAtLocation places the window from the display frame, so the anchor's bottom is
        // converted into a distance from that frame: whatever sits below screen_container
        // (the bottom navigation, when it is shown) is added to the offset
        View activityRoot = findViewById(R.id.root);
        int[] rootLocation = new int[2];
        int[] anchorLocation = new int[2];
        activityRoot.getLocationOnScreen(rootLocation);
        anchor.getLocationOnScreen(anchorLocation);
        int belowAnchor = Math.max(0, (rootLocation[1] + activityRoot.getHeight())
                - (anchorLocation[1] + anchor.getHeight()));
        int y = offset + belowAnchor;
        try {
            playerPill.showAtLocation(anchor, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, y);
        } catch (RuntimeException failed) {
            Log.d(TAG, "pill popup could not show: " + failed);
            return;
        }
        Log.d(TAG, "pill popup shown: offset=" + offset + " belowAnchor=" + belowAnchor
                + " y=" + y + " showing=" + playerPill.isShowing());
        recitationBar.post(() -> Log.d(TAG, "pill popup laid out: w=" + recitationBar.getWidth()
                + " h=" + recitationBar.getHeight() + " showing=" + playerPill.isShowing()));
    }

    private void dismissPlayerPill() {
        if (playerPill != null && playerPill.isShowing()) {
            playerPill.dismiss();
            Log.d(TAG, "pill popup dismissed");
        }
    }

    private void updateRecitationBar() {
        if (playingSura == 0) {
            Log.d(TAG, "pill hidden: no ayah playing");
            dismissPlayerPill();
            return;
        }
        if (!ensurePlayerPill()) {
            return;
        }
        recitationRef.setText(db.suraName(playingSura) + " " + arabic(playingAyah));
        if (recitationReciter != null) {
            recitationReciter.setText(reciterName(chosenReciter));
        }
        boolean playing = false;
        if (reciter != null) {
            try {
                playing = reciter.isPlaying();
            } catch (IllegalStateException ignored) {
                // the player is between ayahs
            }
        }
        recitationToggle.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        // The footer he sees (السابقة / number / التالية) is drawn inside the page item, so
        // the pill clears it with a fixed offset: 10dp item padding + 1dp rule + 4dp footer
        // padding + a 12sp line is about 30dp, and 38dp leaves a small gap.
        float density = getResources().getDisplayMetrics().density;
        int offset = Math.round(38 * density);
        if (recitationFooter != null && recitationFooter.getVisibility() == View.VISIBLE) {
            offset += recitationFooter.getHeight();
        }
        // the memorisation bar owns the strip above the footer while it is on: the pill sits
        // above the bar rather than on it, and the bar's own offset is read here so the two
        // move together if the bar is ever shifted again
        if (tasmee3.on) {
            int barHeight = tasmee3Bar == null
                    ? Math.round(46 * density) : tasmee3Bar.getHeight();
            offset = Math.round(48 * density) + barHeight + Math.round(8 * density);
            if (recitationFooter != null && recitationFooter.getVisibility() == View.VISIBLE) {
                offset += recitationFooter.getHeight();
            }
        }
        showPlayerPill(offset);
        Log.d(TAG, "pill shown: sura=" + playingSura + " ayah=" + playingAyah + " margin=" + offset
                + " reciter=" + chosenReciter);
    }

    private void highlightPlayingAyah() {
        if (readerAdapter == null) {
            return;
        }
        if (playingSura == 0) {
            readerAdapter.clearPlaying();
            return;
        }
        Ayah playing = db.ayah(playingSura, playingAyah);
        readerAdapter.setPlaying(playingSura, playingAyah, playing == null ? 0 : playing.page);
    }

    private void showTafsir(int sura, int ayah) {
        if (tafsirSources.isEmpty()) {
            toast("التفسير غير متاح بعد");
            return;
        }
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_tafsir, null);
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(view);

        ((TextView) view.findViewById(R.id.tafsir_ref))
                .setText("سورة " + db.suraName(sura) + " · الآية " + arabic(ayah));

        final int primaryIndex = 0;
        final int secondaryIndex = Math.min(4, tafsirSources.size() - 1);

        ChipGroup chips = view.findViewById(R.id.tafsir_chips);
        for (int i = 0; i < tafsirSources.size(); i++) {
            TafsirSource source = tafsirSources.get(i);
            Chip chip = new Chip(this);
            chip.setId(View.generateViewId());
            chip.setText(source.nameAr);
            chip.setCheckable(true);
            chip.setClickable(true);
            chip.setTag(source.id);
            chip.setChecked(i == primaryIndex);
            chips.addView(chip);
        }

        TextView singleText = view.findViewById(R.id.tafsir_text);
        TextView textA = view.findViewById(R.id.tafsir_a);
        TextView textB = view.findViewById(R.id.tafsir_b);
        View singleMode = view.findViewById(R.id.single_mode);
        View compareMode = view.findViewById(R.id.compare_mode);
        MaterialSwitch compareSwitch = view.findViewById(R.id.compare_switch);
        Spinner spinnerA = view.findViewById(R.id.spinner_a);
        Spinner spinnerB = view.findViewById(R.id.spinner_b);

        List<String> names = new ArrayList<>();
        for (TafsirSource source : tafsirSources) {
            names.add(source.nameAr);
        }
        ArrayAdapter<String> spinnerAdapter =
                new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerA.setAdapter(spinnerAdapter);
        spinnerB.setAdapter(spinnerAdapter);
        spinnerA.setSelection(primaryIndex, false);
        spinnerB.setSelection(secondaryIndex, false);

        final String[] selected = new String[]{tafsirSources.get(primaryIndex).id};

        loadTafsirInto(singleText, selected[0], sura, ayah);

        chips.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                return;
            }
            View checked = group.findViewById(checkedIds.get(0));
            if (checked != null && checked.getTag() != null) {
                selected[0] = (String) checked.getTag();
                loadTafsirInto(singleText, selected[0], sura, ayah);
            }
        });

        compareSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            singleMode.setVisibility(isChecked ? View.GONE : View.VISIBLE);
            compareMode.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            if (isChecked) {
                loadTafsirInto(textA, tafsirSources.get(spinnerA.getSelectedItemPosition()).id, sura, ayah);
                loadTafsirInto(textB, tafsirSources.get(spinnerB.getSelectedItemPosition()).id, sura, ayah);
            }
        });

        android.widget.AdapterView.OnItemSelectedListener spinnerListener =
                new android.widget.AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(android.widget.AdapterView<?> parent, View selectedView,
                                               int position, long id) {
                        TextView target = parent == spinnerA ? textA : textB;
                        loadTafsirInto(target, tafsirSources.get(position).id, sura, ayah);
                    }

                    @Override
                    public void onNothingSelected(android.widget.AdapterView<?> parent) {
                    }
                };
        spinnerA.setOnItemSelectedListener(spinnerListener);
        spinnerB.setOnItemSelectedListener(spinnerListener);

        // the way into the library. findById on this sheet's own view: an id that is not
        // here returns null, so the tap is wired only when the row is really there
        View more = view.findViewById(R.id.tafsir_more);
        if (more != null) {
            more.setClickable(true);
            more.setOnClickListener(v -> {
                Log.d(TAG, "tafsir more tapped sura=" + sura + " ayah=" + ayah);
                dialog.dismiss();
                showTafsirLibrary();
            });
        } else {
            Log.d(TAG, "tafsir more: row missing from the sheet");
        }

        dialog.setOnShowListener(d -> {
            View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
        });
        dialog.show();
    }

    private void loadTafsirInto(TextView target, String sourceId, int sura, int ayah) {
        target.setText("…");
        new Thread(() -> {
            String text = tafsirText(sourceId, sura, ayah);
            runOnUiThread(() -> {
                if (text == null || text.trim().isEmpty()) {
                    target.setText("لا يوجد نص لهذا المصدر عند هذه الآية.");
                } else {
                    target.setText(text);
                }
            });
        }).start();
    }

    private String tafsirText(String sourceId, int sura, int ayah) {
        String key = sourceId + "/" + sura;
        Map<Integer, String> pack = tafsirCache.get(key);
        if (pack == null) {
            pack = readTafsirPack(sourceId, sura);
            tafsirCache.put(key, pack);
        }
        return pack.get(ayah);
    }

    private Map<Integer, String> readTafsirPack(String sourceId, int sura) {
        Map<Integer, String> map = new HashMap<>();
        // a downloaded tafsir lives in the app's files directory in the same pack format
        // as the bundled ones, so both are read by the same loop below
        File downloaded = new File(tafsirDir(sourceId), sura + ".jsonl.gz");
        if (downloaded.isFile() && downloaded.length() > 0) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new GZIPInputStream(new FileInputStream(downloaded)), StandardCharsets.UTF_8))) {
                readPackLines(reader, map);
            } catch (Exception e) {
                Log.d(TAG, "tafsir pack " + downloaded + ": " + e.getMessage());
            }
            return map;
        }
        try (BufferedReader reader = openGzip("tafsir/" + sourceId + "/" + sura + ".jsonl.gz")) {
            readPackLines(reader, map);
        } catch (Exception e) {
            // a missing pack shows as "no text for this source" in the sheet
        }
        return map;
    }

    private static void readPackLines(BufferedReader reader, Map<Integer, String> map)
            throws IOException, org.json.JSONException {
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                continue;
            }
            JSONArray row = new JSONArray(line);
            map.put(row.getInt(0), row.getString(1));
        }
    }

    // ---------------------------------------------------------------- hadith

    /** Where a collection's pack comes from. */
    static final int SOURCE_HADITH_API = 0;
    static final int SOURCE_HADEETHENC = 1;

    /** The encyclopedia of explanations, which is also where حديث اليوم comes from. */
    static final String ENCYCLOPEDIA_ID = "hadeethenc";

    static final String ENCYCLOPEDIA_URL = "https://hadeethenc.com/downloads/sqlite/ar.sqlite.zip";

    /** One of the collections the library offers for download. */
    static class HadithBook {
        final String id;
        final String nameAr;
        final String authorAr;
        final long bytes;
        /**
         * Whether the collection is divided into kitabs. The six books are; the three
         * forty-collection sets and the encyclopedia are one block of hadiths with no
         * chapter level, so they open straight to their hadiths in order instead of to a
         * list of chapters.
         */
        final boolean sections;
        final int source;
        /** The label the library groups this collection under. */
        final String group;

        HadithBook(String id, String nameAr, String authorAr, long bytes) {
            this(id, nameAr, authorAr, bytes, true, SOURCE_HADITH_API, "الكتب الستة");
        }

        HadithBook(String id, String nameAr, String authorAr, long bytes, boolean sections,
                   String group) {
            this(id, nameAr, authorAr, bytes, sections, SOURCE_HADITH_API, group);
        }

        HadithBook(String id, String nameAr, String authorAr, long bytes, boolean sections,
                   int source, String group) {
            this.id = id;
            this.nameAr = nameAr;
            this.authorAr = authorAr;
            this.bytes = bytes;
            this.sections = sections;
            this.source = source;
            this.group = group;
        }
    }

    /** Navigation levels for Android's back action inside the hadith library. */
    private static final int HADITH_NAV_BOOKS = 1;
    private static final int HADITH_NAV_CHAPTERS = 2;
    private static final int HADITH_NAV_LIST = 3;
    private static final int HADITH_NAV_DETAIL = 4;

    static class HadithNavState {
        final int screen;
        final HadithBook book;
        final int section;

        HadithNavState(int screen, HadithBook book, int section) {
            this.screen = screen;
            this.book = book;
            this.section = section;
        }
    }

    /** A chapter's list-order endpoints and the first hadith of its next chapter. */
    static class HadithSectionBounds {
        int firstHadithNumber = -1;
        int lastHadithNumber = -1;
        int nextSection = -1;
        int nextHadithNumber = -1;
    }

    /**
     * The collections the library offers: the six books he chose, then the three
     * forty-collection sets, then the encyclopedia of explanations. The sizes are the real
     * size of what the app downloads for each one.
     */
    static final HadithBook[] HADITH_BOOKS = {
            new HadithBook("bukhari", "صحيح البخاري", "الإمام البخاري (ت ٢٥٦هـ)", 9409647L),
            new HadithBook("muslim", "صحيح مسلم", "الإمام مسلم (ت ٢٦١هـ)", 8329204L),
            new HadithBook("abudawud", "سنن أبي داود", "أبو داود السجستاني (ت ٢٧٥هـ)", 6623115L),
            new HadithBook("tirmidhi", "جامع الترمذي", "الترمذي (ت ٢٧٩هـ)", 6583667L),
            new HadithBook("nasai", "سنن النسائي", "النسائي (ت ٣٠٣هـ)", 6447219L),
            new HadithBook("ibnmajah", "سنن ابن ماجه", "ابن ماجه القزويني (ت ٢٧٣هـ)", 4971752L),
            new HadithBook("nawawi", "الأربعون النووية", "الإمام النووي (ت ٦٧٦هـ)",
                    47261L, false, "الأربعينات"),
            new HadithBook("qudsi", "الأربعون القدسية", "جمعها المحدّثون", 53273L, false,
                    "الأربعينات"),
            new HadithBook("dehlawi", "الأربعون للشاه ولي الله الدهلوي",
                    "الشاه ولي الله الدهلوي (ت ١١٧٦هـ)", 7183L, false, "الأربعينات"),
            new HadithBook(ENCYCLOPEDIA_ID, "الموسوعة الحديثية",
                    "hadeethenc.com · شرح وفوائد لكل حديث", 4289107L, false,
                    SOURCE_HADEETHENC, "بالشرح والفوائد"),
    };

    /** The map of the six books' section titles, read from the bundled asset once. */
    private JSONObject hadithSections;

    interface HadithVisitor {
        boolean visit(JSONArray row);
    }

    /**
     * What search compares. The marks come off, so a bare "الصلاة" finds "الصَّلَاة" in the
     * Quran and in a matn alike: tashkeel, tatweel and the Quranic annotation marks are
     * dropped; alef with hamza above, below or a madda becomes a bare alef, as does alef
     * wasla; alef maqsura becomes ya; ta marbuta becomes ha, which is how it is pronounced
     * when the word is not in construct. Everything that is not an Arabic letter or a digit
     * becomes a space, and runs of spaces collapse.
     */
    static String normalizeArabic(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\u0610' && c <= '\u061A') || (c >= '\u064B' && c <= '\u065F')
                    || (c >= '\u06D6' && c <= '\u06ED') || c == '\u0670' || c == '\u0640') {
                continue;
            }
            if (c == '\u0623' || c == '\u0625' || c == '\u0622' || c == '\u0671') {
                c = '\u0627';
            } else if (c == '\u0649') {
                c = '\u064A';
            } else if (c == '\u0629') {
                c = '\u0647';
            }
            if ((c >= '\u0600' && c <= '\u06FF') || Character.isDigit(c)) {
                out.append(c);
            } else {
                out.append(' ');
            }
        }
        return out.toString().replaceAll("\\s+", " ").trim();
    }

    /** The grade in Arabic, whatever language the source used for it. */
    static String hadithGradeAr(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }
        String v = value.trim();
        String low = v.toLowerCase(Locale.US);
        if (low.contains("bukhari") && low.contains("muslim")) {
            return "صحيح — متفق عليه";
        }
        if (low.contains("hasan") && low.contains("sahih")) {
            return "حسن صحيح";
        }
        if (low.contains("isnaad") || low.contains("isnad")) {
            if (low.contains("hasan")) {
                return "إسناده حسن";
            }
            if (low.contains("sahih")) {
                return "إسناده صحيح";
            }
        }
        if (low.contains("sahih")) {
            return "صحيح";
        }
        if (low.contains("hasan")) {
            return "حسن";
        }
        if (low.contains("da'if") || low.contains("daif") || low.contains("zaeef")
                || low.contains("da`if")) {
            return "ضعيف";
        }
        if (low.contains("munkar")) {
            return "منكر";
        }
        if (low.contains("shadh") || low.contains("shaz")) {
            return "شاذ";
        }
        if (low.contains("maudu") || low.contains("mawdu")) {
            return "موضوع";
        }
        if (low.contains("matruk")) {
            return "متروك";
        }
        return v;
    }

    /** The grader's name in Arabic where the source gives it in Latin letters. */
    static String hadithGraderAr(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "";
        }
        String n = name.trim();
        String low = n.toLowerCase(Locale.US);
        if (low.contains("albani")) {
            return "الألباني";
        }
        if (low.contains("arna")) {
            return "شعيب الأرناؤوط";
        }
        if (low.contains("shakir")) {
            return "أحمد محمد شاكر";
        }
        if (low.contains("zubair") || low.contains("zubayr")) {
            return "زبير علي زئي";
        }
        if (low.contains("darussalam") || low.contains("dar as salam")) {
            return "دار السلام";
        }
        if (low.contains("baqi")) {
            return "محمد فؤاد عبد الباقي";
        }
        if (low.contains("bukhari")) {
            return "البخاري";
        }
        if (low.contains("muslim")) {
            return "مسلم";
        }
        if (low.contains("tirmidhi")) {
            return "الترمذي";
        }
        if (low.contains("abu dawud") || low.contains("abudawud")) {
            return "أبو داود";
        }
        if (low.contains("nasai")) {
            return "النسائي";
        }
        if (low.contains("ibn majah")) {
            return "ابن ماجه";
        }
        if (low.contains("hakim")) {
            return "الحاكم";
        }
        if (low.contains("ahmad")) {
            return "أحمد شاكر";
        }
        return n;
    }

    private File hadithDir() {
        return new File(getFilesDir(), "hadith");
    }

    private File hadithFile(String id) {
        return new File(hadithDir(), id + ".jsonl.gz");
    }

    /** Section titles per book, from the bundled asset: {book: {section: title}}. */
    private JSONObject hadithSectionTitles() {
        if (hadithSections == null) {
            try {
                hadithSections = new JSONObject(new String(
                        readAsset(getAssets(), "hadith_chapters.json"), StandardCharsets.UTF_8));
            } catch (Exception e) {
                Log.d(TAG, "hadith chapters asset: " + e.getMessage());
                hadithSections = new JSONObject();
            }
        }
        return hadithSections;
    }

    private String hadithSectionTitle(String bookId, int section) {
        JSONObject book = hadithSectionTitles().optJSONObject(bookId);
        JSONObject sections = book == null ? null : book.optJSONObject("sections");
        String title = sections == null ? "" : sections.optString(String.valueOf(section));
        return title == null ? "" : title;
    }

    private List<Integer> hadithChapterNumbers(String bookId) {
        JSONObject book = hadithSectionTitles().optJSONObject(bookId);
        JSONObject sections = book == null ? null : book.optJSONObject("sections");
        List<Integer> keys = new ArrayList<>();
        if (sections != null) {
            for (java.util.Iterator<String> it = sections.keys(); it.hasNext(); ) {
                try {
                    keys.add(Integer.parseInt(it.next()));
                } catch (NumberFormatException ignored) {
                    // a nonnumeric label cannot be a chapter number
                }
            }
        }
        Collections.sort(keys);
        return keys;
    }

    private void cacheHadithSectionIndex(HadithBook book,
                                         Map<Integer, HadithSectionBounds> index) {
        List<Integer> chapters = hadithChapterNumbers(book.id);
        for (int i = 0; i < chapters.size(); i++) {
            HadithSectionBounds current = index.get(chapters.get(i));
            if (current == null || current.firstHadithNumber < 0) {
                continue;
            }
            for (int j = i + 1; j < chapters.size(); j++) {
                int nextSection = chapters.get(j);
                HadithSectionBounds next = index.get(nextSection);
                if (next != null && next.firstHadithNumber >= 0) {
                    current.nextSection = nextSection;
                    current.nextHadithNumber = next.firstHadithNumber;
                    break;
                }
            }
        }
        hadithChapterIndex.put(book.id, index);
    }

    private Map<Integer, HadithSectionBounds> getHadithSectionIndex(HadithBook book) {
        Map<Integer, HadithSectionBounds> cached = hadithChapterIndex.get(book.id);
        if (cached != null) {
            return cached;
        }
        Map<Integer, HadithSectionBounds> index = new HashMap<>();
        if (book.sections) {
            forEachHadith(book.id, row -> {
                int section = row.optInt(1, -1);
                int number = row.optInt(0, -1);
                if (section >= 0 && number >= 0) {
                    HadithSectionBounds bounds = index.get(section);
                    if (bounds == null) {
                        bounds = new HadithSectionBounds();
                        bounds.firstHadithNumber = number;
                        index.put(section, bounds);
                    }
                    bounds.lastHadithNumber = number;
                }
                return true;
            });
            cacheHadithSectionIndex(book, index);
        }
        return index;
    }

    private HadithBook hadithBook(String id) {
        for (HadithBook book : HADITH_BOOKS) {
            if (book.id.equals(id)) {
                return book;
            }
        }
        return null;
    }

    /** Streams one collection's file, newest read at the end of the file, in order. */
    private void forEachHadith(String id, HadithVisitor visitor) {
        File file = hadithFile(id);
        if (!file.isFile()) {
            return;
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream(file)), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                if (!visitor.visit(new JSONArray(line))) {
                    return;
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "hadith read " + id + ": " + e.getMessage());
        }
    }

    private void showHadithBooks() {
        exitFullScreen();
        View view = inflate(R.layout.screen_hadith_books);
        view.setTag(new HadithNavState(HADITH_NAV_BOOKS, null, -1));
        view.findViewById(R.id.hadith_books_back).setOnClickListener(v -> showHome());
        view.findViewById(R.id.hadith_books_search).setOnClickListener(v -> showSearch());
        LinearLayout content = view.findViewById(R.id.hadith_books_content);
        hadithRows.clear();
        String lastGroup = "";
        for (HadithBook book : HADITH_BOOKS) {
            if (!book.group.equals(lastGroup)) {
                content.addView(libraryGroupLabel(book.group));
                lastGroup = book.group;
            }
            content.addView(hadithBookRow(book));
        }
        TextView note = new TextView(this);
        note.setText("الكتب تُنزَّل من hadith-api (fawazahmed0) بترخيص Unlicense، وشرح "
                + "الأحاديث من hadeethenc.com (الموسوعة الحديثية)، وتُحفظ داخل التطبيق "
                + "فتعمل بعد ذلك بلا إنترنت. والدرجة منسوبة لمن صحّحها.");
        note.setTextSize(11f);
        note.setTextColor(resColor(R.color.sage_dim));
        note.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteParams.setMargins(0, dp(6), 0, dp(10));
        note.setLayoutParams(noteParams);
        content.addView(note);
        TextView sharhLibrary = new TextView(this);
        sharhLibrary.setText("شروح الأحاديث ›");
        sharhLibrary.setTextSize(15f);
        sharhLibrary.setTypeface(null, Typeface.BOLD);
        sharhLibrary.setTextColor(resColor(R.color.gold_bright));
        LinearLayout.LayoutParams sharhLibraryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sharhLibraryParams.setMargins(0, dp(6), 0, dp(10));
        sharhLibrary.setLayoutParams(sharhLibraryParams);
        sharhLibrary.setOnClickListener(v -> showSharhLibrary());
        content.addView(sharhLibrary);

        TextView storiesLink = new TextView(this);
        storiesLink.setText("قصص الأنبياء والصحابة ›");
        storiesLink.setTextSize(15f);
        storiesLink.setTypeface(null, Typeface.BOLD);
        storiesLink.setTextColor(resColor(R.color.gold_bright));
        LinearLayout.LayoutParams storiesParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        storiesParams.setMargins(0, 0, 0, dp(10));
        storiesLink.setLayoutParams(storiesParams);
        storiesLink.setOnClickListener(v -> showStories());
        content.addView(storiesLink);
        setScreen(view);
        checkNavItem(R.id.nav_hadiths);
    }

    /** A quiet label over a group of rows in the hadith library. */
    private TextView libraryGroupLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(13f);
        label.setTypeface(null, Typeface.BOLD);
        label.setTextColor(resColor(R.color.gold_accent));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(6), 0, dp(8));
        label.setLayoutParams(params);
        return label;
    }

    /** A gold heading inside the hadith screen, over الشرح or الفوائد. */
    private TextView hadithHeading(String text) {
        TextView heading = new TextView(this);
        heading.setText(text);
        heading.setTextSize(13f);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(resColor(R.color.gold_accent));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(16), 0, dp(8));
        heading.setLayoutParams(params);
        return heading;
    }

    private View hadithBookRow(HadithBook book) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundColor(resColor(R.color.card));
        int pad = dp(14);
        row.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, 0, 0, dp(10));
        row.setLayoutParams(rowParams);

        TextView name = new TextView(this);
        name.setText(book.nameAr);
        name.setTextSize(15f);
        name.setTypeface(null, Typeface.BOLD);
        name.setTextColor(resColor(R.color.cream));
        row.addView(name);

        TextView meta = new TextView(this);
        meta.setText(book.authorAr + " · " + sizeText(book.bytes));
        meta.setTextSize(12f);
        meta.setTextColor(resColor(R.color.sage));
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaParams.setMargins(0, dp(4), 0, dp(10));
        meta.setLayoutParams(metaParams);
        row.addView(meta);

        LinearLayout progressRow = progressRow();
        row.addView(progressRow);
        ProgressBar progress = (ProgressBar) progressRow.getTag();

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        TextView action = new TextView(this);
        action.setTextSize(13f);
        action.setGravity(Gravity.CENTER);
        action.setPadding(dp(16), dp(8), dp(16), dp(8));
        actions.addView(action);

        TextView status = new TextView(this);
        status.setTextSize(12f);
        status.setTextColor(resColor(R.color.sage));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusParams.setMargins(dp(12), 0, 0, 0);
        status.setLayoutParams(statusParams);
        actions.addView(status);

        TextView delete = new TextView(this);
        delete.setText("حذف");
        delete.setTextSize(13f);
        delete.setGravity(Gravity.CENTER);
        delete.setPadding(dp(14), dp(8), dp(14), dp(8));
        delete.setBackgroundResource(R.drawable.bg_library_button_alt);
        delete.setTextColor(resColor(R.color.green_dark));
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        deleteParams.setMargins(dp(8), 0, 0, 0);
        delete.setLayoutParams(deleteParams);
        delete.setOnClickListener(v -> deleteHadithBook(book));
        actions.addView(delete);

        row.addView(actions);

        TafsirRow holder = new TafsirRow();
        holder.status = status;
        holder.action = action;
        holder.progress = progress;
        holder.progressRow = progressRow;
        holder.percent = (TextView) progressRow.getChildAt(1);
        holder.delete = delete;
        hadithRows.put(book.id, holder);
        action.setOnClickListener(v -> onHadithAction(book));
        applyHadithRowState(book);
        return row;
    }

    private void applyHadithRowState(HadithBook book) {
        TafsirRow row = hadithRows.get(book.id);
        if (row == null) {
            return;
        }
        boolean running = hadithDownload != null && book.id.equals(hadithDownload.book.id);
        boolean installed = db.installedHadithIds().contains(book.id);
        if (row.delete != null) {
            row.delete.setVisibility(installed && !running ? View.VISIBLE : View.GONE);
        }
        if (running) {
            row.action.setText("إلغاء");
            row.action.setBackgroundResource(R.drawable.bg_library_button_alt);
            row.action.setTextColor(resColor(R.color.green_dark));
            row.progressRow.setVisibility(View.VISIBLE);
            row.status.setVisibility(View.VISIBLE);
            row.status.setText(hadithDownload.progressText);
            return;
        }
        row.progressRow.setVisibility(View.GONE);
        row.status.setVisibility(View.VISIBLE);
        if (installed) {
            row.action.setText("فتح");
            row.action.setBackgroundResource(R.drawable.bg_library_button);
            row.action.setTextColor(resColor(R.color.white));
            row.status.setText("مُحمّل · " + sizeText(hadithFile(book.id).length()));
        } else {
            row.action.setText("تحميل");
            row.action.setBackgroundResource(R.drawable.bg_library_button);
            row.action.setTextColor(resColor(R.color.white));
            row.status.setText("غير مُحمّل");
        }
    }

    private void onHadithAction(HadithBook book) {
        if (hadithDownload != null && book.id.equals(hadithDownload.book.id)) {
            hadithDownload.cancel();
            return;
        }
        if (db.installedHadithIds().contains(book.id)) {
            showHadithChapters(book);
            return;
        }
        startHadithDownload(book);
    }

    private void deleteHadithBook(HadithBook book) {
        hadithFile(book.id).delete();
        hadithChapterIndex.remove(book.id);
        db.removeInstalledHadith(book.id);
        applyHadithRowState(book);
        toast("حُذف " + book.nameAr);
    }

    private void showHadithChapters(HadithBook book) {
        exitFullScreen();
        // A collection with no kitabs goes straight to its hadiths; so does one whose
        // chapter titles are missing, rather than showing an empty chapter list.
        if (!book.sections) {
            showHadithList(book, -1);
            return;
        }
        View view = inflate(R.layout.screen_list);
        view.setTag(new HadithNavState(HADITH_NAV_CHAPTERS, book, -1));
        ((TextView) view.findViewById(R.id.list_title)).setText(book.nameAr);
        view.findViewById(R.id.list_back).setOnClickListener(v -> showHadithBooks());
        List<Row> rows = new ArrayList<>();
        List<Integer> keys = hadithChapterNumbers(book.id);
        for (int index : keys) {
            Row row = new Row();
            row.number = arabic(index);
            row.title = hadithSectionTitle(book.id, index);
            row.meta = "";
            row.action = () -> showHadithList(book, index);
            rows.add(row);
        }
        if (rows.isEmpty()) {
            Log.d(TAG, "hadith chapters empty, opening flat: " + book.id);
            showHadithList(book, -1);
            return;
        }
        bindRows(view, rows);
        setScreen(view);
        checkNavItem(R.id.nav_hadiths);
    }

    /** The hadiths of one kitab, or of the whole collection when section is -1. */
    private void showHadithList(HadithBook book, int section) {
        exitFullScreen();
        View view = inflate(R.layout.screen_list);
        view.setTag(new HadithNavState(HADITH_NAV_LIST, book, section));
        String title = section < 0 ? book.nameAr : hadithSectionTitle(book.id, section);
        ((TextView) view.findViewById(R.id.list_title))
                .setText(title.isEmpty() ? "الكتاب " + arabic(section) : title);
        view.findViewById(R.id.list_back).setOnClickListener(v -> {
            if (section < 0) {
                showHadithBooks();
            } else {
                showHadithChapters(book);
            }
        });
        List<Row> rows = new ArrayList<>();
        Map<Integer, HadithSectionBounds> scannedSections = book.sections
                ? new HashMap<>() : null;
        forEachHadith(book.id, row -> {
            int hadithNumber = row.optInt(0);
            int rowSection = row.optInt(1);
            if (scannedSections != null && hadithNumber >= 0 && rowSection >= 0) {
                HadithSectionBounds bounds = scannedSections.get(rowSection);
                if (bounds == null) {
                    bounds = new HadithSectionBounds();
                    bounds.firstHadithNumber = hadithNumber;
                    scannedSections.put(rowSection, bounds);
                }
                bounds.lastHadithNumber = hadithNumber;
            }
            if (section >= 0 && rowSection != section) {
                return true;
            }
            Row item = new Row();
            item.number = arabic(hadithNumber);
            String text = row.optString(2);
            String heading = row.optString(8);
            item.title = heading.isEmpty()
                    ? (text.length() > 160 ? text.substring(0, 160) + "…" : text)
                    : heading;
            item.meta = row.optString(4);
            item.readKind = "hadith";
            item.readCollectionId = book.id;
            item.readItemId = String.valueOf(hadithNumber);
            // Only the number is captured, not the row: a flat collection lists thousands
            // of hadiths, and holding every parsed row would keep the whole pack in memory.
            item.action = () -> showHadith(book, hadithNumber);
            rows.add(item);
            return true;
        });
        if (scannedSections != null) {
            cacheHadithSectionIndex(book, scannedSections);
            HadithSectionBounds bounds = scannedSections.get(section);
            if (section >= 0 && bounds != null && bounds.nextSection >= 0
                    && bounds.nextHadithNumber >= 0) {
                Row nextBook = new Row();
                nextBook.nextBookButton = true;
                String nextTitle = hadithSectionTitle(book.id, bounds.nextSection);
                nextBook.title = "الكتاب التالي: " + (nextTitle.isEmpty()
                        ? "الكتاب " + arabic(bounds.nextSection) : nextTitle);
                final int nextSection = bounds.nextSection;
                nextBook.action = () -> showHadithList(book, nextSection);
                rows.add(nextBook);
            }
        }
        if (section < 0) {
            Log.d(TAG, "hadith flat list " + book.id + ": " + rows.size() + " hadiths");
        }
        bindRows(view, rows);
        setScreen(view);
        checkNavItem(R.id.nav_hadiths);
    }

    private void showHadith(HadithBook book, int number) {
        exitFullScreen();
        View contentView = inflate(R.layout.screen_hadith);
        HadithSwipeContainer view = new HadithSwipeContainer(this);
        view.setBackgroundColor(resColor(R.color.app_bg));
        view.addView(contentView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        view.setTag(new HadithNavState(HADITH_NAV_DETAIL, book, -1));
        TextView back = view.findViewById(R.id.hadith_back);
        back.setOnClickListener(v -> {
            if (book.sections) {
                showHadithChapters(book);
            } else {
                showHadithList(book, -1);
            }
        });
        TextView title = view.findViewById(R.id.hadith_title);
        LinearLayout body = view.findViewById(R.id.hadith_body);
        final JSONArray[] found = new JSONArray[]{null};
        final int[] previousHadith = new int[]{-1};
        final int[] nextHadith = new int[]{-1};
        final int[] lastHadith = new int[]{-1};
        forEachHadith(book.id, row -> {
            if (found[0] != null) {
                nextHadith[0] = row.optInt(0, -1);
                return false;
            }
            int rowNumber = row.optInt(0, -1);
            if (rowNumber == number) {
                found[0] = row;
                previousHadith[0] = lastHadith[0];
                return true;
            }
            lastHadith[0] = rowNumber;
            return true;
        });
        if (found[0] == null) {
            title.setText(book.nameAr);
            toast("الحديث غير موجود في الملف المحمّل");
            setScreen(view);
            return;
        }
        JSONArray row = found[0];
        final int section = row.optInt(1);
        int listSection = book.sections && hadithChapterNumbers(book.id).contains(section)
                ? section : -1;
        view.setTag(new HadithNavState(HADITH_NAV_DETAIL, book, listSection));
        back.setOnClickListener(v -> showHadithList(book, listSection));
        String sectionTitle = book.sections ? hadithSectionTitle(book.id, section) : "";
        title.setText(book.sections
                ? book.nameAr + " · " + (sectionTitle.isEmpty()
                        ? "الكتاب " + arabic(section) : sectionTitle)
                : book.nameAr);

        CheckBox readHadith = createReadCheckBox("hadith", book.id, String.valueOf(number));
        LinearLayout.LayoutParams readHadithParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        readHadithParams.setMargins(0, 0, 0, dp(8));
        body.addView(readHadith, readHadithParams);

        String grade = row.optString(4);
        String grader = row.optString(3);
        String heading = row.optString(8);
        if (!heading.isEmpty()) {
            TextView headingView = new TextView(this);
            headingView.setText(heading);
            headingView.setTextSize(15f);
            headingView.setTypeface(null, Typeface.BOLD);
            headingView.setTextColor(resColor(R.color.gold_bright));
            headingView.setLineSpacing(dp(4), 1f);
            LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            headingParams.setMargins(0, 0, 0, dp(12));
            headingView.setLayoutParams(headingParams);
            body.addView(headingView);
        }
        TextView gradeView = new TextView(this);
        gradeView.setText(grade.isEmpty() ? "لم تُذكر درجة لهذا الحديث"
                : "الدرجة: " + grade + (grader.isEmpty() ? "" : " — " + grader));
        gradeView.setTextSize(13f);
        gradeView.setTextColor(resColor(R.color.gold_accent));
        gradeView.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams gradeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gradeParams.setMargins(0, 0, 0, dp(12));
        gradeView.setLayoutParams(gradeParams);
        body.addView(gradeView);

        TextView matn = new TextView(this);
        matn.setText(row.optString(2));
        matn.setTextSize(16f);
        matn.setTextColor(resColor(R.color.cream));
        matn.setLineSpacing(dp(7), 1f);
        body.addView(matn);

        // The explanation and the benefits travel in the pack with the matn, so a
        // collection that carries them shows them here in the order they are read.
        String explanation = row.optString(6);
        if (!explanation.isEmpty()) {
            body.addView(hadithHeading("الشرح"));
            TextView sharh = new TextView(this);
            sharh.setText(explanation);
            sharh.setTextSize(15f);
            sharh.setTextColor(resColor(R.color.cream));
            sharh.setLineSpacing(dp(6), 1f);
            body.addView(sharh);
        }
        String hints = row.optString(7);
        if (!hints.isEmpty()) {
            body.addView(hadithHeading("الفوائد"));            for (String hint : hints.split("\n")) {
                if (hint.trim().isEmpty()) {
                    continue;
                }
                TextView benefit = new TextView(this);
                benefit.setText("• " + hint.trim());
                benefit.setTextSize(14f);
                benefit.setTextColor(resColor(R.color.sage));
                benefit.setLineSpacing(dp(5), 1f);
                LinearLayout.LayoutParams benefitParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                benefitParams.setMargins(0, 0, 0, dp(6));
                benefit.setLayoutParams(benefitParams);
                body.addView(benefit);
            }
        }

        // The book's own commentary, when that commentary is installed and has an entry for
        // this number. It sits under the matn, and the heading names which sharh it is.
        String sharhBody = sharhText(book.id, number);
        if (!sharhBody.isEmpty()) {
            SharhEdition edition = sharhEdition(book.id);
            body.addView(hadithHeading(edition == null ? "الشرح" : "الشرح — " + edition.titleAr));
            TextView sharhView = new TextView(this);
            sharhView.setText(sharhBody);
            sharhView.setTextSize(15f);
            sharhView.setTextColor(resColor(R.color.cream));
            sharhView.setLineSpacing(dp(6), 1f);
            body.addView(sharhView);
        }

        TextView meta = new TextView(this);
        String reference = row.optString(9);
        meta.setText("رقم الحديث: " + arabic(number)
                + (book.sections ? " · الكتاب " + arabic(section)
                        + (sectionTitle.isEmpty() ? "" : " (" + sectionTitle + ")") : "")
                + (reference.isEmpty() ? "" : "\nالمصادر: " + reference));
        meta.setTextSize(12f);
        meta.setTextColor(resColor(R.color.sage));
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaParams.setMargins(0, dp(14), 0, dp(16));
        meta.setLayoutParams(metaParams);
        body.addView(meta);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        final String shareText = row.optString(2)
                + (explanation.isEmpty() ? "" : "\n\nالشرح:\n" + explanation)
                + "\n\n[" + book.nameAr + " · حديث "
                + arabic(number) + (grade.isEmpty() ? "" : " · " + grade
                + (grader.isEmpty() ? "" : " — " + grader))
                + (book.source == SOURCE_HADEETHENC ? " · hadeethenc.com" : "") + "]";
        TextView copy = new TextView(this);
        copy.setText("نسخ");
        copy.setTextSize(13f);
        copy.setGravity(Gravity.CENTER);
        copy.setPadding(dp(20), dp(10), dp(20), dp(10));
        copy.setBackgroundResource(R.drawable.bg_library_button);
        copy.setTextColor(resColor(R.color.white));
        copy.setOnClickListener(v -> {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("حديث", shareText));
                toast("نُسخ الحديث");
            }
        });
        actions.addView(copy);

        TextView share = new TextView(this);
        share.setText("مشاركة");
        share.setTextSize(13f);
        share.setGravity(Gravity.CENTER);
        share.setPadding(dp(20), dp(10), dp(20), dp(10));
        share.setBackgroundResource(R.drawable.bg_library_button_alt);
        share.setTextColor(resColor(R.color.green_dark));
        LinearLayout.LayoutParams shareParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shareParams.setMargins(dp(10), 0, 0, 0);
        share.setLayoutParams(shareParams);
        share.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, shareText);
            startActivity(Intent.createChooser(intent, "مشاركة الحديث"));
        });
        actions.addView(share);
        body.addView(actions);

        if (book.sections && listSection >= 0) {
            HadithSectionBounds bounds = getHadithSectionIndex(book).get(section);
            if (bounds != null && bounds.lastHadithNumber == number
                    && bounds.nextHadithNumber >= 0 && bounds.nextSection >= 0) {
                String nextTitle = hadithSectionTitle(book.id, bounds.nextSection);
                TextView next = new TextView(this);
                next.setText("الباب التالي: " + (nextTitle.isEmpty()
                        ? "الكتاب " + arabic(bounds.nextSection) : nextTitle));
                next.setTextSize(14f);
                next.setTypeface(null, Typeface.BOLD);
                next.setGravity(Gravity.CENTER);
                next.setPadding(dp(16), dp(13), dp(16), dp(13));
                next.setBackgroundResource(R.drawable.bg_library_button);
                next.setTextColor(resColor(R.color.white));
                LinearLayout.LayoutParams nextParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nextParams.setMargins(0, dp(18), 0, dp(8));
                next.setLayoutParams(nextParams);
                final int nextHadithNumber = bounds.nextHadithNumber;
                next.setOnClickListener(v -> showHadith(book, nextHadithNumber));
                body.addView(next);
            }
        }

        attachHadithSwipeNavigation((HadithSwipeContainer) view,
                previousHadith[0], nextHadith[0],
                () -> showHadith(book, previousHadith[0]),
                () -> showHadith(book, nextHadith[0]));
        setScreen(view);
        checkNavItem(R.id.nav_hadiths);
    }

    /**
     * Horizontal page-like swipes through the current book's file order. The custom
     * container intercepts only clearly horizontal drags, leaving the long reading scroll
     * vertical and ordinary. A release must still be beyond the commit distance.
     */
    private void attachHadithSwipeNavigation(HadithSwipeContainer container,
                                             int previousNumber, int nextNumber,
                                             Runnable previousAction, Runnable nextAction) {
        if (container == null || (previousNumber < 0 && nextNumber < 0)) {
            return;
        }
        TextView arrow = new TextView(this);
        arrow.setTextSize(38f);
        arrow.setTextColor(resColor(R.color.gold_bright));
        arrow.setTypeface(null, Typeface.BOLD);
        arrow.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable background =
                new android.graphics.drawable.GradientDrawable();
        background.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        background.setColor(Color.argb(190, 28, 35, 30));
        arrow.setBackground(background);
        arrow.setVisibility(View.GONE);
        FrameLayout.LayoutParams arrowParams = new FrameLayout.LayoutParams(dp(68), dp(68),
                Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        arrowParams.rightMargin = dp(18);
        container.addView(arrow, arrowParams);
        arrow.bringToFront();
        container.setNavigation(previousNumber >= 0, nextNumber >= 0,
                previousAction, nextAction, arrow, dp(18), dp(72));
    }

    /** The hadith page root, which watches gestures without intercepting vertical scrolling. */
    public static class HadithSwipeContainer extends FrameLayout {
        private float downX;
        private float downY;
        private boolean trackingHorizontal;
        private boolean canPrevious;
        private boolean canNext;
        private int touchSlop;
        private int commitDistance;
        private int arrowInset;
        private Runnable previousAction;
        private Runnable nextAction;
        private TextView arrow;

        public HadithSwipeContainer(Context context) {
            super(context);
            float density = context.getResources().getDisplayMetrics().density;
            touchSlop = Math.round(18f * density);
            commitDistance = Math.round(72f * density);
            setClickable(true);
        }

        void setNavigation(boolean canPrevious, boolean canNext,
                           Runnable previousAction, Runnable nextAction,
                           TextView arrow, int arrowInset, int commitDistance) {
            this.canPrevious = canPrevious;
            this.canNext = canNext;
            this.previousAction = previousAction;
            this.nextAction = nextAction;
            this.arrow = arrow;
            this.arrowInset = arrowInset;
            this.commitDistance = commitDistance;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                trackingHorizontal = false;
                hideArrow();
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.2f
                        && hasDestination(dx)) {
                    trackingHorizontal = true;
                    updateArrow(dx);
                } else {
                    hideArrow();
                }
            }

            boolean handled = super.dispatchTouchEvent(event);
            if (action == MotionEvent.ACTION_UP) {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                boolean commit = trackingHorizontal && Math.abs(dx) >= commitDistance
                        && Math.abs(dx) > Math.abs(dy) * 1.2f && hasDestination(dx);
                Runnable destination = dx > 0 ? previousAction : nextAction;
                hideArrow();
                trackingHorizontal = false;
                if (commit && destination != null) {
                    post(destination);
                }
            } else if (action == MotionEvent.ACTION_CANCEL) {
                hideArrow();
                trackingHorizontal = false;
            }
            return handled;
        }

        private boolean hasDestination(float dx) {
            return dx > 0 ? canPrevious : dx < 0 && canNext;
        }

        private void updateArrow(float dx) {
            if (arrow == null || Math.abs(dx) < touchSlop || !hasDestination(dx)) {
                hideArrow();
                return;
            }
            arrow.setText(dx > 0 ? "→" : "←");
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    Math.round(68f * getResources().getDisplayMetrics().density),
                    Math.round(68f * getResources().getDisplayMetrics().density),
                    Gravity.CENTER_VERTICAL | (dx > 0 ? Gravity.RIGHT : Gravity.LEFT));
            if (dx > 0) {
                params.rightMargin = arrowInset;
            } else {
                params.leftMargin = arrowInset;
            }
            arrow.setLayoutParams(params);
            arrow.setVisibility(View.VISIBLE);
        }

        private void hideArrow() {
            if (arrow != null) {
                arrow.setVisibility(View.GONE);
            }
        }
    }

    private void startHadithDownload(HadithBook book) {
        if (hadithDownload != null) {
            toast("انتظر انتهاء التحميل الحالي");
            return;
        }
        hadithDownload = book.source == SOURCE_HADEETHENC
                ? new EncyclopediaDownload(book) : new HadithDownload(book);
        hadithDownload.start();
        applyHadithRowState(book);
    }

    /**
     * A download of one collection in progress, whichever source it comes from: the row
     * state, the cancel button and the progress line behave the same for all of them.
     */
    private abstract class CollectionDownload extends Thread {

        final HadithBook book;
        volatile boolean cancelled;
        /** Set before the first byte arrives, so the row never shows an empty status. */
        volatile String progressText = "جارٍ التحميل…";

        CollectionDownload(HadithBook book, String name) {
            super(name);
            this.book = book;
        }

        void cancel() {
            cancelled = true;
            toast("جارٍ الإلغاء…");
        }

        void progress(int written, int total) {
            progressText = arabic(written) + " / " + arabic(total);
            runOnUiThread(() -> {
                TafsirRow row = hadithRows.get(book.id);
                if (row == null) {
                    return;
                }
                row.status.setText(progressText);
                int percent = total <= 0 ? 0 : (int) (100L * written / total);
                row.progress.setProgress(percent);
                row.percent.setText(arabic(percent) + "٪");
            });
        }

        void finish(boolean complete, String message) {
            runOnUiThread(() -> {
                if (hadithDownload == this) {
                    hadithDownload = null;
                }
                if (complete) {
                    db.addInstalledHadith(book.id, book.nameAr, hadithFile(book.id).length());
                    toast("تم تحميل " + book.nameAr);
                } else if (message != null) {
                    toast(message);
                }
                applyHadithRowState(book);
            });
        }
    }

    /** One request for the whole collection, then it is written out as the local pack. */
    private class HadithDownload extends CollectionDownload {

        HadithDownload(HadithBook book) {
            super(book, "hadith-download");
        }

        @Override
        public void run() {
            File dir = hadithDir();
            if (!dir.exists() && !dir.mkdirs()) {
                finish(false, "تعذّر إنشاء مجلد التحميل");
                return;
            }
            File target = hadithFile(book.id);
            File temp = new File(dir, book.id + ".jsonl.gz.part");
            int written = 0;
            try {
                byte[] body = fetchHadithCollection(book.id);
                JSONObject root = new JSONObject(new String(body, StandardCharsets.UTF_8));
                JSONArray hadiths = root.optJSONArray("hadiths");
                int total = hadiths == null ? 0 : hadiths.length();
                try (Writer writer = new BufferedWriter(new OutputStreamWriter(
                        new GZIPOutputStream(new FileOutputStream(temp)),
                        StandardCharsets.UTF_8))) {
                    for (int i = 0; i < total; i++) {
                        if (cancelled) {
                            throw new IOException("cancelled");
                        }
                        JSONObject h = hadiths.optJSONObject(i);
                        if (h == null) {
                            continue;
                        }
                        JSONObject reference = h.optJSONObject("reference");
                        int number = h.optInt("hadithnumber");
                        int section = reference == null ? 0 : reference.optInt("book");
                        String text = h.optString("text").replace("<br>", "\n")
                                .replace("<br/>", "\n").replace("<br />", "\n");
                        String grader = "";
                        String grade = "";
                        JSONArray grades = h.optJSONArray("grades");
                        if (grades != null && grades.length() > 0) {
                            JSONObject first = grades.optJSONObject(0);
                            if (first != null) {
                                grader = hadithGraderAr(first.optString("name"));
                                grade = hadithGradeAr(first.optString("grade"));
                            }
                        }
                        JSONArray line = new JSONArray();
                        line.put(number);
                        line.put(section);
                        line.put(text);
                        line.put(grader);
                        line.put(grade);
                        line.put(normalizeArabic(text));
                        writer.write(line.toString());
                        writer.write("\n");
                        written++;
                        if (written % 200 == 0) {
                            progress(written, total);
                        }
                    }
                }
                if (!temp.renameTo(target)) {
                    throw new IOException("تعذّر حفظ الملف");
                }
                finish(true, null);
            } catch (Exception e) {
                temp.delete();
                Log.d(TAG, "hadith download " + book.id + ": " + e);
                finish(false, cancelled ? "أُلغي التحميل" : "تعذّر التحميل");
            }
        }
    }

    /**
     * The encyclopedia publishes its whole Arabic content as one SQLite file inside a zip,
     * so this is one download of about 4.3 MB rather than thousands of requests. The
     * database is read once and written out as the same gzipped JSONL pack every other
     * collection uses, so the list, the reader and the search cannot tell where a pack came
     * from. Each line also carries what the six books do not: the explanation, the
     * benefits, the title and the sources.
     */
    private class EncyclopediaDownload extends CollectionDownload {

        EncyclopediaDownload(HadithBook book) {
            super(book, "hadeethenc-download");
        }

        @Override
        public void run() {
            File dir = hadithDir();
            if (!dir.exists() && !dir.mkdirs()) {
                finish(false, "تعذّر إنشاء مجلد التحميل");
                return;
            }
            File zip = new File(dir, book.id + ".zip");
            File database = new File(dir, book.id + ".sqlite");
            File target = hadithFile(book.id);
            File temp = new File(dir, book.id + ".jsonl.gz.part");
            SQLiteDatabase source = null;
            int written = 0;
            try {
                byte[] body = fetchBytes(ENCYCLOPEDIA_URL);
                Log.d(TAG, "hadeethenc zip " + body.length + " bytes");
                writeFile(zip, body);
                unzipSingleFile(zip, database);
                source = SQLiteDatabase.openDatabase(database.getAbsolutePath(), null,
                        SQLiteDatabase.OPEN_READONLY);
                int total = 0;
                try (Cursor counter = source.rawQuery("SELECT COUNT(*) FROM hadeeths", null)) {
                    if (counter.moveToFirst()) {
                        total = counter.getInt(0);
                    }
                }
                Log.d(TAG, "hadeethenc rows " + total);
                try (Writer writer = new BufferedWriter(new OutputStreamWriter(
                        new GZIPOutputStream(new FileOutputStream(temp)),
                        StandardCharsets.UTF_8));
                     Cursor cursor = source.rawQuery("SELECT id, title, hadeeth, attribution,"
                             + " grade, explanation, hints, reference FROM hadeeths ORDER BY id",
                             null)) {
                    while (cursor.moveToNext()) {
                        if (cancelled) {
                            throw new IOException("cancelled");
                        }
                        String matn = cursor.isNull(2) ? "" : cursor.getString(2);
                        JSONArray line = new JSONArray();
                        line.put(written + 1);
                        line.put(0);
                        line.put(matn);
                        line.put(cursor.isNull(3) ? "" : cursor.getString(3));
                        line.put(cursor.isNull(4) ? "" : cursor.getString(4));
                        line.put(normalizeArabic(matn));
                        line.put(cursor.isNull(5) ? "" : cursor.getString(5));
                        line.put(hintsText(cursor.isNull(6) ? "" : cursor.getString(6)));
                        line.put(cursor.isNull(1) ? "" : cursor.getString(1));
                        line.put(cursor.isNull(7) ? "" : cursor.getString(7));
                        line.put(cursor.getInt(0));
                        writer.write(line.toString());
                        writer.write("\n");
                        written++;
                        if (written % 100 == 0) {
                            progress(written, total);
                        }
                    }
                }
                if (written == 0) {
                    throw new IOException("no rows");
                }
                if (!temp.renameTo(target)) {
                    throw new IOException("تعذّر حفظ الملف");
                }
                Log.d(TAG, "hadeethenc pack " + target.length() + " bytes, " + written
                        + " hadiths");
                finish(true, null);
            } catch (Exception e) {
                temp.delete();
                Log.d(TAG, "hadeethenc download: " + e);
                finish(false, cancelled ? "أُلغي التحميل" : "تعذّر التحميل");
            } finally {
                if (source != null) {
                    source.close();
                }
                zip.delete();
                database.delete();
            }
        }

        /** The benefits arrive as a JSON array in one column; they are shown one a line. */
        private String hintsText(String raw) {
            if (raw == null || raw.isEmpty()) {
                return "";
            }
            try {
                JSONArray array = new JSONArray(raw);
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < array.length(); i++) {
                    String hint = array.optString(i).trim();
                    if (hint.isEmpty()) {
                        continue;
                    }
                    if (out.length() > 0) {
                        out.append('\n');
                    }
                    out.append(hint);
                }
                return out.toString();
            } catch (Exception e) {
                return raw;
            }
        }
    }

    /** Fetches one URL with the app's user agent; anything but 200 is an error. */
    private byte[] fetchBytes(String url) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(120000);
            connection.setRequestProperty("User-Agent", "Athr/1.0");
            int code = connection.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            return readAllBytes(connection.getInputStream());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void writeFile(File target, byte[] body) throws IOException {
        try (java.io.OutputStream out = new FileOutputStream(target)) {
            out.write(body);
        }
    }

    /** Writes the first file of a zip to target, whatever the entry happens to be called. */
    private static void unzipSingleFile(File zip, File target) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(
                new FileInputStream(zip)))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                try (java.io.OutputStream out = new FileOutputStream(target)) {
                    byte[] buffer = new byte[16384];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
                return;
            }
        }
        throw new IOException("zip is empty");
    }

    private byte[] fetchHadithCollection(String id) throws IOException {
        String[] urls = {
                "https://cdn.jsdelivr.net/gh/fawazahmed0/hadith-api@1/editions/ara-" + id + ".min.json",
                "https://cdn.jsdelivr.net/gh/fawazahmed0/hadith-api@main/editions/ara-" + id + ".json",
        };
        IOException last = null;
        for (String url : urls) {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(60000);
                connection.setRequestProperty("User-Agent", "Athr/1.0");
                int code = connection.getResponseCode();
                if (code != 200) {
                    throw new IOException("HTTP " + code);
                }
                return readAllBytes(connection.getInputStream());
            } catch (IOException e) {
                last = e;
                Log.d(TAG, "hadith fetch " + url + ": " + e.getMessage());
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
        throw last == null ? new IOException("لا مصدر") : last;
    }

    // --------------------------------------------------------------- search

    private void showSearch() {
        exitFullScreen();
        View view = inflate(R.layout.screen_search);
        view.findViewById(R.id.search_back).setOnClickListener(v -> showHome());
        EditText field = view.findViewById(R.id.search_field);
        LinearLayout results = view.findViewById(R.id.search_results);
        Runnable go = () -> {
            String query = field.getText().toString();
            if (query.trim().isEmpty()) {
                toast("اكتب كلمة للبحث");
                return;
            }
            field.clearFocus();
            runSearch(query, results);
        };
        view.findViewById(R.id.search_go).setOnClickListener(v -> go.run());
        field.setOnEditorActionListener((v, actionId, event) -> {
            go.run();
            return true;
        });
        results.removeAllViews();
        TextView hint = new TextView(this);
        hint.setText("البحث في القرآن كله، وفي كتب الحديث المحمّلة عندك، وفي أسماء أصحاب القصص من الصحابة والتابعين والزهاد.");
        hint.setTextSize(13f);
        hint.setTextColor(resColor(R.color.sage));
        results.addView(hint);
        setScreen(view);
    }

    private void runSearch(String raw, LinearLayout results) {
        final String query = normalizeArabic(raw);
        if (query.isEmpty()) {
            toast("اكتب حروفا عربية");
            return;
        }
        results.removeAllViews();
        TextView working = new TextView(this);
        working.setText("جارٍ البحث…");
        working.setTextSize(13f);
        working.setTextColor(resColor(R.color.sage));
        results.addView(working);

        new Thread(() -> {
            final List<Object[]> ayahs = db.searchAyahs(query, 30);
            final List<Object[]> hadiths = new ArrayList<>();
            int installed = 0;
            final int limit = 60;
            List<List<Object[]>> perBook = new ArrayList<>();
            for (HadithBook book : HADITH_BOOKS) {
                if (!db.installedHadithIds().contains(book.id)) {
                    continue;
                }
                installed++;
                List<Object[]> found = new ArrayList<>();
                forEachHadith(book.id, row -> {
                    if (row.optString(5).contains(query)) {
                        found.add(new Object[]{book.id, row.optInt(0), row.optInt(1),
                                row.optString(2), row.optString(4)});
                    }
                    return found.size() < limit;
                });
                perBook.add(found);
            }
            // One match from each installed collection in turn, so a small collection is
            // not crowded out by a large one that matches the same word.
            for (int round = 0; hadiths.size() < limit; round++) {
                boolean took = false;
                for (List<Object[]> found : perBook) {
                    if (round >= found.size()) {
                        continue;
                    }
                    hadiths.add(found.get(round));
                    took = true;
                    if (hadiths.size() >= limit) {
                        break;
                    }
                }
                if (!took) {
                    break;
                }
            }
            final List<Story> storyHits = new ArrayList<>();
            for (Story story : loadStories()) {
                if (storyMatches(story, query)) {
                    storyHits.add(story);
                }
            }
            final int books = installed;
            runOnUiThread(() -> renderSearchResults(results, query, storyHits, ayahs, hadiths, books));
        }).start();
    }

    /**
     * A story answers to the name it is listed under, to its fuller name with the nasab and the
     * kunya, to its headline, and to the laqabs صفة الصفوة itself gives him, so «أبو هريرة»,
     * «عبد الرحمن بن صخر» and «الفاروق» each find the man they belong to.
     */
    private static boolean storyMatches(Story story, String query) {
        String[] fields = {story.name, story.fullName, story.title};
        for (String field : fields) {
            if (field != null && normalizeArabic(field).contains(query)) {
                return true;
            }
        }
        for (String alias : story.aliases) {
            if (normalizeArabic(alias).contains(query)) {
                return true;
            }
        }
        return false;
    }

    private void renderSearchResults(LinearLayout results, String query, List<Story> storyHits,
                                     List<Object[]> ayahs,
                                     List<Object[]> hadiths, int installedBooks) {
        results.removeAllViews();
        addSearchHeading(results, "قصص (" + arabic(storyHits.size()) + ")");
        if (storyHits.isEmpty()) {
            addSearchLine(results, "لا قصة بهذا الاسم.", false, null);
        }
        for (Story story : storyHits) {
            String meta = story.name + (story.group.isEmpty() ? "" : " · " + story.group);
            addSearchLine(results, meta + "\n" + story.title, true, () -> showStory(story));
        }
        addSearchHeading(results, "آيات (" + arabic(ayahs.size()) + ")");
        if (ayahs.isEmpty()) {
            addSearchLine(results, "لا آية مطابقة.", false, null);
        }
        for (Object[] row : ayahs) {
            int sura = (Integer) row[0];
            int ayah = (Integer) row[1];
            String text = (String) row[2];
            String snippet = snippet(text, query, 140);
            addSearchLine(results, db.suraName(sura) + " · " + arabic(ayah) + "\n" + snippet,
                    true, () -> openAyah(db.ayah(sura, ayah)));
        }
        addSearchHeading(results, "أحاديث (" + arabic(hadiths.size()) + ")");
        if (installedBooks == 0) {
            addSearchLine(results, "لا كتب حديث محمّلة بعد. حمّلها من «الأحاديث» ليصير البحث فيها.",
                    false, null);
        } else if (hadiths.isEmpty()) {
            addSearchLine(results, "لا حديث مطابق في الكتب المحمّلة.", false, null);
        }
        for (Object[] row : hadiths) {
            HadithBook book = hadithBook((String) row[0]);
            int number = (Integer) row[1];
            String text = (String) row[3];
            String grade = (String) row[4];
            String snippet = snippet(text, query, 140);
            String meta = (book == null ? "" : book.nameAr) + " · حديث " + arabic(number)
                    + (grade.isEmpty() ? "" : " · " + grade);
            addSearchLine(results, meta + "\n" + snippet, true,
                    () -> {
                        if (book != null) {
                            showHadith(book, number);
                        }
                    });
        }
    }

    private void addSearchHeading(LinearLayout parent, String text) {
        TextView heading = new TextView(this);
        heading.setText(text);
        heading.setTextSize(14f);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(resColor(R.color.gold_accent));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(6), 0, dp(8));
        heading.setLayoutParams(params);
        parent.addView(heading);
    }

    private void addSearchLine(LinearLayout parent, String text, boolean clickable, Runnable action) {
        TextView line = new TextView(this);
        line.setText(text);
        line.setTextSize(14f);
        line.setLineSpacing(dp(4), 1f);
        line.setTextColor(resColor(clickable ? R.color.cream : R.color.sage));
        if (clickable) {
            line.setBackgroundColor(resColor(R.color.card));
            line.setPadding(dp(12), dp(12), dp(12), dp(12));
            line.setOnClickListener(v -> action.run());
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(8));
        line.setLayoutParams(params);
        parent.addView(line);
    }

    /** A window of the text around the match, so the result shows why it matched. */
    private static String snippet(String text, String query, int span) {
        String norm = normalizeArabic(text);
        int at = norm.indexOf(query);
        if (at < 0) {
            return text.length() > span ? text.substring(0, span) + "…" : text;
        }
        int from = Math.max(0, at - span / 3);
        int to = Math.min(text.length(), from + span);
        return (from > 0 ? "…" : "") + text.substring(Math.min(from, text.length()),
                Math.min(to, text.length())) + (to < text.length() ? "…" : "");
    }

    // ------------------------------------------------------------------ sharh

    /** How many commentary entries go into one gzip member of the pack. */
    static final int SHARH_BLOCK = 100;

    /**
     * The commentaries are published by msh3ban74/mishkat-data, pinned to one commit so a
     * later change upstream cannot silently change what a download means. jsDelivr serves the
     * same commit; raw.githubusercontent is the fallback.
     */
    static final String SHARH_COMMIT = "f59558c1cff63e84a08d2b9a860931b71c6d81b5";

    static final String SHARH_BASE =
            "https://cdn.jsdelivr.net/gh/msh3ban74/mishkat-data@" + SHARH_COMMIT + "/";

    static final String SHARH_FALLBACK_BASE =
            "https://raw.githubusercontent.com/msh3ban74/mishkat-data/" + SHARH_COMMIT + "/";

    /** One commentary that can be downloaded, keyed to the book it explains. */
    static class SharhEdition {
        final String id;
        final String titleAr;
        final String authorAr;
        final long bytes;
        final String file;

        SharhEdition(String id, String titleAr, String authorAr, long bytes, String file) {
            this.id = id;
            this.titleAr = titleAr;
            this.authorAr = authorAr;
            this.bytes = bytes;
            this.file = file;
        }
    }

    /**
     * The commentaries that were checked against this app's own packs before being listed:
     * the same hadith number has to carry the same matn in the commentary's book and in ours,
     * and the entry under that number has to quote the matn it is filed under.
     *
     * Muslim and an-Nasa'i have no entry on purpose. The sources that carry Sharh an-Nawawi
     * number Muslim in merged units (3,020 of them) rather than in the 7,563 hadiths this app
     * holds, so there is no numbering to join on. The Sindi hashia on an-Nasa'i does share our
     * numbering, but its entries sit on the chapter and the neighbouring hadiths rather than
     * on the hadith under that number, so it fails the second check. A commentary under the
     * wrong hadith is worse than none.
     */
    static final SharhEdition[] SHARH_CATALOG = {
            new SharhEdition("bukhari", "فتح الباري شرح صحيح البخاري",
                    "الحافظ ابن حجر العسقلاني (ت ٨٥٢هـ)", 11615176L, "sharh_bukhari.json.gz"),
            new SharhEdition("abudawud", "عون المعبود شرح سنن أبي داود",
                    "شمس الحق العظيم آبادي (ت ١٣٢٩هـ)", 3057486L, "sharh_abudawud.json.gz"),
            new SharhEdition("tirmidhi", "تحفة الأحوذي شرح جامع الترمذي",
                    "المباركفوري (ت ١٣٥٣هـ)", 2593524L, "sharh_tirmidhi.json.gz"),
            new SharhEdition("ibnmajah", "حاشية السندي على سنن ابن ماجه",
                    "نور الدين السندي (ت ١١٣٨هـ)", 335542L, "sharh_ibnmajah.json.gz"),
    };

    private File sharhDir() {
        return new File(getFilesDir(), "sharh");
    }

    private File sharhPack(String id) {
        return new File(sharhDir(), id + ".jsonl.gz");
    }

    private File sharhIndexFile(String id) {
        return new File(sharhDir(), id + ".idx");
    }

    private SharhEdition sharhEdition(String id) {
        for (SharhEdition edition : SHARH_CATALOG) {
            if (edition.id.equals(id)) {
                return edition;
            }
        }
        return null;
    }

    /**
     * The commentary entry for one hadith, or "" when that book's commentary is not installed
     * or has nothing under that number.
     */
    private String sharhText(String bookId, int number) {
        File pack = sharhPack(bookId);
        File index = sharhIndexFile(bookId);
        if (!pack.isFile() || !index.isFile()) {
            return "";
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new FileInputStream(index)))) {
            int blocks = in.readInt();
            long[] offsets = new long[blocks];
            for (int i = 0; i < blocks; i++) {
                offsets[i] = in.readLong();
            }
            int count = in.readInt();
            int block = -1;
            for (int i = 0; i < count; i++) {
                int value = in.readInt();
                int at = in.readInt();
                if (value == number) {
                    block = at;
                    break;
                }
            }
            if (block < 0 || block >= blocks) {
                return "";
            }
            try (FileInputStream file = new FileInputStream(pack)) {
                file.getChannel().position(offsets[block]);
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        new GZIPInputStream(file), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        JSONArray row = new JSONArray(line);
                        if (row.optInt(0) == number) {
                            return row.optString(1);
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "sharh read " + bookId + " " + number + ": " + e.getMessage());
        }
        return "";
    }

    private void showSharhLibrary() {
        exitFullScreen();
        Log.d(TAG, "sharh library open");
        View view = inflate(R.layout.screen_sharh_library);
        view.findViewById(R.id.sharh_library_back).setOnClickListener(v -> showHadithBooks());
        LinearLayout content = view.findViewById(R.id.sharh_library_content);
        sharhRows.clear();
        for (SharhEdition edition : SHARH_CATALOG) {
            content.addView(sharhRowView(edition));
        }
        TextView note = new TextView(this);
        note.setText("الشرح يظهر في شاشة الحديث تحت المتن، ولا يظهر إلا إذا كان الكتاب نفسه "
                + "محمّلاً. النصوص من mishkat-data (msh3ban74)، مأخوذة من المكتبة الشاملة "
                + "ومؤلّفوها متقدمون، ومحاذاة كل شرح على ترقيم كتابه هي محاذاة الناشر.");
        note.setTextSize(11f);
        note.setTextColor(resColor(R.color.sage_dim));
        note.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteParams.setMargins(0, dp(6), 0, dp(10));
        note.setLayoutParams(noteParams);
        content.addView(note);
        setScreen(view);
        checkNavItem(R.id.nav_hadiths);
    }

    private View sharhRowView(SharhEdition edition) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundColor(resColor(R.color.card));
        int pad = dp(14);
        row.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, 0, 0, dp(10));
        row.setLayoutParams(rowParams);

        TextView name = new TextView(this);
        name.setText(edition.titleAr);
        name.setTextSize(15f);
        name.setTypeface(null, Typeface.BOLD);
        name.setTextColor(resColor(R.color.cream));
        row.addView(name);

        TextView meta = new TextView(this);
        meta.setText(edition.authorAr + " · " + sizeText(edition.bytes));
        meta.setTextSize(12f);
        meta.setTextColor(resColor(R.color.sage));
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaParams.setMargins(0, dp(4), 0, dp(10));
        meta.setLayoutParams(metaParams);
        row.addView(meta);

        LinearLayout progressRow = progressRow();
        row.addView(progressRow);
        ProgressBar progress = (ProgressBar) progressRow.getTag();

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        TextView action = new TextView(this);
        action.setTextSize(13f);
        action.setGravity(Gravity.CENTER);
        action.setPadding(dp(16), dp(8), dp(16), dp(8));
        actions.addView(action);

        TextView status = new TextView(this);
        status.setTextSize(12f);
        status.setTextColor(resColor(R.color.sage));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusParams.setMargins(dp(12), 0, 0, 0);
        status.setLayoutParams(statusParams);
        actions.addView(status);

        TextView delete = new TextView(this);
        delete.setText("حذف");
        delete.setTextSize(13f);
        delete.setGravity(Gravity.CENTER);
        delete.setPadding(dp(14), dp(8), dp(14), dp(8));
        delete.setBackgroundResource(R.drawable.bg_library_button_alt);
        delete.setTextColor(resColor(R.color.green_dark));
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        deleteParams.setMargins(dp(8), 0, 0, 0);
        delete.setLayoutParams(deleteParams);
        delete.setOnClickListener(v -> deleteSharh(edition));
        actions.addView(delete);

        row.addView(actions);

        TafsirRow holder = new TafsirRow();
        holder.status = status;
        holder.action = action;
        holder.progress = progress;
        holder.progressRow = progressRow;
        holder.percent = (TextView) progressRow.getChildAt(1);
        holder.delete = delete;
        sharhRows.put(edition.id, holder);
        action.setOnClickListener(v -> onSharhAction(edition));
        applySharhRowState(edition);
        return row;
    }

    private void applySharhRowState(SharhEdition edition) {
        TafsirRow row = sharhRows.get(edition.id);
        if (row == null) {
            return;
        }
        boolean running = sharhDownload != null && edition.id.equals(sharhDownload.edition.id);
        boolean installed = db.installedSharhIds().contains(edition.id);
        boolean bookInstalled = db.installedHadithIds().contains(edition.id);
        if (row.delete != null) {
            row.delete.setVisibility(installed && !running ? View.VISIBLE : View.GONE);
        }
        if (running) {
            row.action.setVisibility(View.VISIBLE);
            row.action.setText("إلغاء");
            row.action.setBackgroundResource(R.drawable.bg_library_button_alt);
            row.action.setTextColor(resColor(R.color.green_dark));
            row.progressRow.setVisibility(View.VISIBLE);
            row.status.setVisibility(View.VISIBLE);
            row.status.setText(sharhDownload.progressText);
            return;
        }
        row.progressRow.setVisibility(View.GONE);
        row.status.setVisibility(View.VISIBLE);
        if (installed) {
            row.action.setVisibility(View.GONE);
            row.status.setText("مُحمّل · " + sizeText(sharhPack(edition.id).length())
                    + (bookInstalled ? "" : " · حمّل الكتاب ليظهر"));
        } else {
            row.action.setVisibility(View.VISIBLE);
            row.action.setText("تحميل");
            row.action.setBackgroundResource(R.drawable.bg_library_button);
            row.action.setTextColor(resColor(R.color.white));
            row.status.setText(bookInstalled ? "غير مُحمّل" : "غير مُحمّل · يحتاج الكتاب");
        }
    }

    private void onSharhAction(SharhEdition edition) {
        if (sharhDownload != null && edition.id.equals(sharhDownload.edition.id)) {
            sharhDownload.cancel();
            return;
        }
        if (sharhDownload != null) {
            toast("انتظر انتهاء التحميل الحالي");
            return;
        }
        sharhDownload = new SharhDownload(edition);
        sharhDownload.start();
        applySharhRowState(edition);
    }

    private void deleteSharh(SharhEdition edition) {
        sharhPack(edition.id).delete();
        sharhIndexFile(edition.id).delete();
        db.removeInstalledSharh(edition.id);
        applySharhRowState(edition);
        toast("حُذف " + edition.titleAr);
    }

    /**
     * One commentary: download the source, then rewrite it as the pack the hadith screen reads.
     * The source is a single JSON object holding every entry; it is read as a stream so twelve
     * megabytes never have to exist as one parsed object.
     */
    private class SharhDownload extends Thread {

        final SharhEdition edition;
        volatile boolean cancelled;
        volatile String progressText = "جارٍ التحميل…";

        SharhDownload(SharhEdition edition) {
            super("sharh-download");
            this.edition = edition;
        }

        void cancel() {
            cancelled = true;
            toast("جارٍ الإلغاء…");
        }

        @Override
        public void run() {
            File dir = sharhDir();
            if (!dir.exists() && !dir.mkdirs()) {
                finish(false, "تعذّر إنشاء مجلد الشرح");
                return;
            }
            File source = new File(dir, edition.id + ".src.gz");
            File pack = sharhPack(edition.id);
            File temp = new File(dir, edition.id + ".jsonl.gz.part");
            File indexTemp = new File(dir, edition.id + ".idx.part");
            try {
                fetchSource(source);
                if (cancelled) {
                    throw new IOException("cancelled");
                }
                progressText = "جارٍ التحويل…";
                runOnUiThread(() -> {
                    TafsirRow row = sharhRows.get(edition.id);
                    if (row != null) {
                        row.status.setText(progressText);
                    }
                });
                int entries = writePack(source, temp, indexTemp);
                if (entries == 0) {
                    throw new IOException("no entries");
                }
                if (!temp.renameTo(pack)) {
                    throw new IOException("تعذّر حفظ الملف");
                }
                if (!indexTemp.renameTo(sharhIndexFile(edition.id))) {
                    throw new IOException("تعذّر حفظ الفهرس");
                }
                Log.d(TAG, "sharh " + edition.id + ": " + entries + " entries, "
                        + pack.length() + " bytes");
                finish(true, null);
            } catch (Exception e) {
                temp.delete();
                indexTemp.delete();
                Log.d(TAG, "sharh download " + edition.id + ": " + e);
                finish(false, cancelled ? "أُلغي التحميل" : "تعذّر التحميل");
            } finally {
                source.delete();
            }
        }

        /** Streams the source to disk, so a big commentary shows real byte progress. */
        private void fetchSource(File target) throws IOException {
            String[] urls = {SHARH_BASE + edition.file, SHARH_FALLBACK_BASE + edition.file};
            IOException last = null;
            for (String url : urls) {
                HttpURLConnection connection = null;
                try {
                    connection = (HttpURLConnection) new URL(url).openConnection();
                    connection.setConnectTimeout(20000);
                    connection.setReadTimeout(60000);
                    connection.setRequestProperty("User-Agent", "Athr/1.0");
                    int code = connection.getResponseCode();
                    if (code != 200) {
                        throw new IOException("HTTP " + code);
                    }
                    int total = connection.getContentLength();
                    try (InputStream in = connection.getInputStream();
                         java.io.OutputStream out = new FileOutputStream(target)) {
                        byte[] buffer = new byte[32768];
                        int read;
                        int written = 0;
                        while ((read = in.read(buffer)) != -1) {
                            if (cancelled) {
                                throw new IOException("cancelled");
                            }
                            out.write(buffer, 0, read);
                            written += read;
                            progress(written, total);
                        }
                    }
                    return;
                } catch (IOException e) {
                    last = e;
                    Log.d(TAG, "sharh fetch " + url + ": " + e.getMessage());
                } finally {
                    if (connection != null) {
                        connection.disconnect();
                    }
                }
            }
            throw last == null ? new IOException("لا مصدر") : last;
        }

        private void progress(int written, int total) {
            int percent = total > 0 ? (int) (100L * written / total) : 0;
            progressText = sizeText(written) + (total > 0 ? " / " + sizeText(total) : "");
            runOnUiThread(() -> {
                TafsirRow row = sharhRows.get(edition.id);
                if (row == null) {
                    return;
                }
                row.status.setText(progressText);
                row.progress.setProgress(percent);
                row.percent.setText(arabic(percent) + "٪");
            });
        }

        /**
         * Writes the pack as blocks of a hundred entries, each block its own gzip member, and
         * an index saying which block holds which number. That is what lets the hadith screen
         * read one entry without unpacking twelve megabytes: seek to the block, read at most a
         * hundred lines.
         */
        private int writePack(File source, File pack, File indexFile) throws IOException {
            int entries = 0;
            int block = 0;
            List<Long> offsets = new ArrayList<>();
            List<Integer> numbers = new ArrayList<>();
            List<Integer> entryBlocks = new ArrayList<>();
            List<String> lines = new ArrayList<>();
            List<Integer> lineNumbers = new ArrayList<>();
            try (FileOutputStream out = new FileOutputStream(pack);
                 JsonReader reader = new JsonReader(new InputStreamReader(
                         new GZIPInputStream(new FileInputStream(source)),
                         StandardCharsets.UTF_8))) {
                reader.beginObject();
                while (reader.hasNext()) {
                    if (!"entries".equals(reader.nextName())) {
                        reader.skipValue();
                        continue;
                    }
                    reader.beginArray();
                    while (reader.hasNext()) {
                        if (cancelled) {
                            throw new IOException("cancelled");
                        }
                        int number = 0;
                        String text = "";
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String field = reader.nextName();
                            if ("num".equals(field)) {
                                number = reader.nextInt();
                            } else if ("sharh".equals(field)) {
                                text = reader.nextString();
                            } else {
                                reader.skipValue();
                            }
                        }
                        reader.endObject();
                        if (number <= 0 || text == null || text.trim().isEmpty()) {
                            continue;
                        }
                        JSONArray line = new JSONArray();
                        line.put(number);
                        line.put(text.trim());
                        lines.add(line.toString());
                        lineNumbers.add(number);
                        entries++;
                        if (lines.size() >= SHARH_BLOCK) {
                            block = flushBlock(out, lines, lineNumbers, offsets, numbers,
                                    entryBlocks, block);
                        }
                    }
                    reader.endArray();
                }
                reader.endObject();
                block = flushBlock(out, lines, lineNumbers, offsets, numbers, entryBlocks, block);
            }
            try (DataOutputStream index = new DataOutputStream(new BufferedOutputStream(
                    new FileOutputStream(indexFile)))) {
                index.writeInt(offsets.size());
                for (long offset : offsets) {
                    index.writeLong(offset);
                }
                index.writeInt(numbers.size());
                for (int i = 0; i < numbers.size(); i++) {
                    index.writeInt(numbers.get(i));
                    index.writeInt(entryBlocks.get(i));
                }
            }
            return entries;
        }

        private int flushBlock(FileOutputStream out, List<String> lines,
                               List<Integer> lineNumbers, List<Long> offsets,
                               List<Integer> numbers, List<Integer> entryBlocks, int block)
                throws IOException {
            if (lines.isEmpty()) {
                return block;
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(buffer)) {
                for (String line : lines) {
                    gzip.write(line.getBytes(StandardCharsets.UTF_8));
                    gzip.write('\n');
                }
            }
            offsets.add(out.getChannel().position());
            out.write(buffer.toByteArray());
            for (int i = 0; i < lines.size(); i++) {
                numbers.add(lineNumbers.get(i));
                entryBlocks.add(block);
            }
            lines.clear();
            lineNumbers.clear();
            return block + 1;
        }

        private void finish(boolean complete, String message) {
            runOnUiThread(() -> {
                if (sharhDownload == this) {
                    sharhDownload = null;
                }
                if (complete) {
                    db.addInstalledSharh(edition.id, edition.titleAr, edition.authorAr,
                            sharhPack(edition.id).length());
                    toast("تم تحميل " + edition.titleAr);
                } else if (message != null) {
                    toast(message);
                }
                applySharhRowState(edition);
            });
        }
    }


    // ---------------------------------------------------------------- stories

    /** One story as it is stored in assets/stories, with the shape the sample defined. */
    static class Story {
        String id = "";
        String name = "";
        String title = "";
        String summary = "";
        String fullName = "";
        String group = "";
        String sourcesNote = "";
        /** What the book itself calls him: «الصديق», «الفاروق», «سيد الخزرج». */
        final List<String> aliases = new ArrayList<>();
        final List<StoryChapter> chapters = new ArrayList<>();
        final List<StoryPoint> events = new ArrayList<>();
        final List<StoryPoint> lessons = new ArrayList<>();
        final List<StorySource> sources = new ArrayList<>();
        final List<StoryPoint> review = new ArrayList<>();
        /** The card of the book this story comes from, when it is not the main book. */
        final List<String> sourceCard = new ArrayList<>();

        boolean hasImage() {
            for (StoryChapter chapter : chapters) {
                if (!chapter.image.isEmpty()) {
                    return true;
                }
            }
            return false;
        }

        String thumbnail() {
            for (StoryChapter chapter : chapters) {
                if (!chapter.image.isEmpty()) {
                    return chapter.image;
                }
            }
            return "";
        }
    }

    static class StoryChapter {
        String title = "";
        String body = "";
        String image = "";
    }

    static class StoryPoint {
        String title = "";
        String text = "";
        String reference = "";
    }

    static class StorySource {
        String label = "";
        String quote = "";
        String reference = "";
    }

    /** The stories, read once from assets. */
    private List<Story> stories;

    /** Decoded story pictures, small and few: eight is more than any screen shows at once. */
    private final Map<String, Bitmap> storyImages =
            new LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
                    return size() > 8;
                }
            };

    private void showStories() {
        exitFullScreen();
        View view = inflate(R.layout.screen_stories);
        view.findViewById(R.id.stories_back).setOnClickListener(v -> showHome());
        final LinearLayout root = (LinearLayout) view;
        final LinearLayout content = view.findViewById(R.id.stories_content);
        final List<Story> loadedStories = new ArrayList<>();
        final String[] groupValues = {"نبي", "صحابي", "زاهد", "تابعي"};
        final String[] groupLabels = {"أنبياء", "صحابة", "زاهد", "تابعي"};
        final String[] selectedGroup = {groupValues[0]};
        final boolean[] storiesLoaded = {false};
        final TextView[] groupTabs = new TextView[groupValues.length];

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        tabs.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout.LayoutParams tabsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        tabsParams.setMargins(dp(12), dp(8), dp(12), dp(4));
        root.addView(tabs, 1, tabsParams);
        for (int i = 0; i < groupValues.length; i++) {
            final String group = groupValues[i];
            TextView tab = storyGroupTab(groupLabels[i]);
            groupTabs[i] = tab;
            LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            tabParams.setMargins(dp(2), 0, dp(2), 0);
            tabs.addView(tab, tabParams);
            tab.setOnClickListener(v -> {
                selectedGroup[0] = group;
                updateStoryGroupTabs(groupTabs, groupValues, selectedGroup[0]);
                if (storiesLoaded[0]) {
                    renderStories(content, storiesForGroup(loadedStories, selectedGroup[0]));
                }
            });
        }
        updateStoryGroupTabs(groupTabs, groupValues, selectedGroup[0]);

        TextView loading = new TextView(this);
        loading.setText("جارٍ التحميل…");
        loading.setTextSize(13f);
        loading.setTextColor(resColor(R.color.sage));
        content.addView(loading);
        setScreen(view);
        new Thread(() -> {
            final List<Story> found = loadStories();
            runOnUiThread(() -> {
                loadedStories.clear();
                loadedStories.addAll(found);
                storiesLoaded[0] = true;
                renderStories(content, storiesForGroup(loadedStories, selectedGroup[0]));
            });
        }).start();
    }

    private TextView storyGroupTab(String label) {
        TextView tab = new TextView(this);
        tab.setText(label);
        tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tab.setTypeface(null, Typeface.BOLD);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(dp(4), 0, dp(4), 0);
        tab.setClickable(true);
        tab.setFocusable(true);
        return tab;
    }

    private void updateStoryGroupTabs(TextView[] tabs, String[] groups, String selectedGroup) {
        for (int i = 0; i < tabs.length; i++) {
            boolean selected = groups[i].equals(selectedGroup);
            android.graphics.drawable.GradientDrawable background =
                    new android.graphics.drawable.GradientDrawable();
            background.setColor(resColor(selected ? R.color.gold_bright : R.color.tile));
            background.setCornerRadius(dp(8));
            background.setStroke(dp(1), resColor(R.color.gold_accent));
            tabs[i].setBackground(background);
            tabs[i].setTextColor(resColor(selected ? R.color.app_bg : R.color.gold_bright));
            tabs[i].setSelected(selected);
            tabs[i].setContentDescription(tabs[i].getText()
                    + (selected ? ", مختار" : ", اختر لعرض القصص"));
        }
    }

    private List<Story> storiesForGroup(List<Story> all, String group) {
        List<Story> filtered = new ArrayList<>();
        for (Story story : all) {
            if (group.equals(story.group)) {
                filtered.add(story);
            }
        }
        return filtered;
    }

    private List<Story> loadStories() {
        if (stories != null) {
            return stories;
        }
        List<Story> out = new ArrayList<>();
        try {
            String[] files = getAssets().list("stories");
            if (files != null) {
                List<String> names = new ArrayList<>();
                for (String file : files) {
                    if (file.endsWith(".json") && !"source_card.json".equals(file)) {
                        names.add(file);
                    }
                }
                Collections.sort(names);
                for (String file : names) {
                    try {
                        JSONObject json = new JSONObject(new String(
                                readAsset(getAssets(), "stories/" + file), StandardCharsets.UTF_8));
                        out.add(parseStory(json));
                    } catch (Exception e) {
                        Log.d(TAG, "story " + file + ": " + e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "stories list: " + e.getMessage());
        }
        Collections.sort(out, (a, b) -> {
            int left = storyGroupRank(a.group);
            int right = storyGroupRank(b.group);
            return left != right ? left - right : a.name.compareTo(b.name);
        });
        Log.d(TAG, "stories loaded: " + out.size());
        stories = out;
        return out;
    }

    private static int storyGroupRank(String group) {
        if ("نبي".equals(group)) {
            return 0;
        }
        if ("تابعي".equals(group)) {
            return 2;
        }
        return "زاهد".equals(group) ? 3 : 1;
    }

    private Story parseStory(JSONObject json) {
        Story story = new Story();
        story.id = json.optString("id");
        story.name = json.optString("name");
        story.title = json.optString("title");
        story.summary = json.optString("summary");
        story.fullName = json.optString("fullName");
        story.group = json.optString("group");
        story.sourcesNote = json.optString("sourcesNote");
        JSONObject card = json.optJSONObject("sourceCard");
        if (card != null) {
            String[] cardKeys = {"book", "edition", "digitalCopy", "documentation"};
            String[] cardLabels = {"الكتاب", "الطبعة", "النص الرقمي", "التوثيق"};
            for (int i = 0; i < cardKeys.length; i++) {
                String value = card.optString(cardKeys[i]);
                if (!value.isEmpty()) {
                    story.sourceCard.add(cardLabels[i] + ": " + value);
                }
            }
        }
        JSONArray aliases = json.optJSONArray("aliases");
        for (int i = 0; aliases != null && i < aliases.length(); i++) {
            String alias = aliases.optString(i);
            if (alias != null && !alias.trim().isEmpty()) {
                story.aliases.add(alias.trim());
            }
        }
        JSONArray chapters = json.optJSONArray("chapters");
        for (int i = 0; chapters != null && i < chapters.length(); i++) {
            JSONObject item = chapters.optJSONObject(i);
            if (item == null) {
                continue;
            }
            StoryChapter chapter = new StoryChapter();
            chapter.title = item.optString("title");
            chapter.body = item.optString("body");
            chapter.image = item.optString("image");
            story.chapters.add(chapter);
        }
        JSONArray events = json.optJSONArray("events");
        for (int i = 0; events != null && i < events.length(); i++) {
            JSONObject item = events.optJSONObject(i);
            if (item == null) {
                continue;
            }
            StoryPoint point = new StoryPoint();
            point.text = item.optString("text");
            point.reference = item.optString("page");
            story.events.add(point);
        }
        JSONArray lessons = json.optJSONArray("lessons");
        for (int i = 0; lessons != null && i < lessons.length(); i++) {
            JSONObject item = lessons.optJSONObject(i);
            if (item == null) {
                continue;
            }
            StoryPoint point = new StoryPoint();
            point.title = item.optString("title");
            point.text = item.optString("text");
            point.reference = item.optString("reference");
            story.lessons.add(point);
        }
        JSONArray sources = json.optJSONArray("sources");
        for (int i = 0; sources != null && i < sources.length(); i++) {
            JSONObject item = sources.optJSONObject(i);
            if (item == null) {
                continue;
            }
            StorySource source = new StorySource();
            source.label = item.optString("label");
            source.quote = item.optString("quote");
            source.reference = item.optString("reference");
            story.sources.add(source);
        }
        JSONArray review = json.optJSONArray("reviewNotes");
        for (int i = 0; review != null && i < review.length(); i++) {
            JSONObject item = review.optJSONObject(i);
            if (item == null) {
                continue;
            }
            StoryPoint point = new StoryPoint();
            point.title = item.optString("title");
            point.text = item.optString("text");
            story.review.add(point);
        }
        return story;
    }

    private void renderStories(LinearLayout content, List<Story> list) {
        content.removeAllViews();
        if (list.isEmpty()) {
            content.addView(storyLine("لم تُقرأ القصص من ملفات التطبيق.", 13f, R.color.sage));
            return;
        }
        String lastGroup = "";
        for (Story story : list) {
            if (!story.group.equals(lastGroup)) {
                content.addView(libraryGroupLabel(story.group.isEmpty() ? "قصص" : story.group));
                lastGroup = story.group;
            }
            content.addView(storyRow(story));
        }
        TextView note = new TextView(this);
        note.setText("القصص من «صفة الصفوة» لابن الجوزي، ونصوص المصادر والملاحظات محفوظة كما وردت.");
        note.setTextSize(11f);
        note.setTextColor(resColor(R.color.sage_dim));
        note.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(6), 0, dp(10));
        note.setLayoutParams(params);
        content.addView(note);
    }

    /** An ornate centred header inside a story: rules and diamonds flanking the title. */
    private View storySectionHeader(String text) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blockParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blockParams.setMargins(0, dp(24), 0, dp(14));
        block.setLayoutParams(blockParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        block.addView(row);

        row.addView(sectionRule());
        row.addView(sectionDiamond());

        TextView title = new TextView(this);
        title.setText(text);
        title.setTextSize(18f);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(resColor(R.color.gold_bright));
        title.setPadding(dp(10), 0, dp(10), 0);
        row.addView(title);

        row.addView(sectionDiamond());
        row.addView(sectionRule());

        View stub = new View(this);
        stub.setBackgroundColor(resColor(R.color.gold_accent));
        stub.setAlpha(0.35f);
        LinearLayout.LayoutParams stubParams = new LinearLayout.LayoutParams(dp(56), dp(1));
        stubParams.gravity = Gravity.CENTER_HORIZONTAL;
        stubParams.setMargins(0, dp(9), 0, 0);
        stub.setLayoutParams(stubParams);
        block.addView(stub);
        return block;
    }

    private View sectionRule() {
        View rule = new View(this);
        rule.setBackgroundColor(resColor(R.color.gold_accent));
        rule.setAlpha(0.45f);
        rule.setLayoutParams(new LinearLayout.LayoutParams(0, dp(1), 1f));
        return rule;
    }

    private View sectionDiamond() {
        View diamond = new View(this);
        diamond.setBackgroundColor(resColor(R.color.gold_accent));
        diamond.setLayoutParams(new LinearLayout.LayoutParams(dp(6), dp(6)));
        diamond.setRotation(45f);
        return diamond;
    }

    private View storyRow(Story story) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(resColor(R.color.card));
        int pad = dp(12);
        row.setPadding(pad, pad, pad, pad);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, 0, 0, dp(10));
        row.setLayoutParams(rowParams);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(story.name);
        name.setTextSize(15f);
        name.setTypeface(null, Typeface.BOLD);
        name.setTextColor(resColor(R.color.cream));
        texts.addView(name);

        TextView title = new TextView(this);
        title.setText(story.title);
        title.setTextSize(12f);
        title.setTextColor(resColor(R.color.sage));
        title.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.setMargins(0, dp(3), 0, dp(4));
        title.setLayoutParams(titleParams);
        texts.addView(title);

        row.addView(texts);
        if (!story.id.isEmpty()) {
            CheckBox read = createReadCheckBox("story", "", story.id);
            LinearLayout.LayoutParams readParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            readParams.setMargins(dp(8), 0, 0, 0);
            row.addView(read, readParams);
        }
        row.setOnClickListener(v -> showStory(story));
        return row;
    }

    private CheckBox createReadCheckBox(String kind, String collectionId, String itemId) {
        CheckBox checkBox = new CheckBox(this);
        checkBox.setText("مقروء");
        checkBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        checkBox.setTextColor(resColor(R.color.sage));
        checkBox.setButtonTintList(android.content.res.ColorStateList.valueOf(
                resColor(R.color.gold_accent)));
        checkBox.setChecked(db.isReadItemMarked(kind, collectionId, itemId));
        checkBox.setOnCheckedChangeListener((button, marked) ->
                db.setReadItemMarked(kind, collectionId, itemId, marked));
        return checkBox;
    }

    private void showStory(Story story) {
        exitFullScreen();
        View view = inflate(R.layout.screen_story);
        view.findViewById(R.id.story_back).setOnClickListener(v -> showStories());
        ((TextView) view.findViewById(R.id.story_header_title)).setText(story.name);
        LinearLayout content = view.findViewById(R.id.story_content);

        TextView title = storyLine(story.title, 18f, R.color.gold_bright);
        title.setTypeface(null, Typeface.BOLD);
        title.setLineSpacing(dp(4), 1f);
        content.addView(title);

        if (!story.id.isEmpty()) {
            CheckBox read = createReadCheckBox("story", "", story.id);
            LinearLayout.LayoutParams readParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            readParams.setMargins(0, dp(2), 0, dp(8));
            content.addView(read, readParams);
        }

        TextView summary = storyLine(story.summary, 14f, R.color.cream);
        summary.setLineSpacing(dp(5), 1f);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryParams.setMargins(0, dp(10), 0, dp(4));
        summary.setLayoutParams(summaryParams);
        content.addView(summary);

        for (StoryChapter chapter : story.chapters) {
            content.addView(hadithHeading(chapter.title));
            if (!chapter.image.isEmpty()) {
                ImageView image = new ImageView(this);
                image.setAdjustViewBounds(true);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setBackgroundColor(resColor(R.color.green_dark));
                LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                imageParams.setMargins(0, 0, 0, dp(10));
                image.setLayoutParams(imageParams);
                content.addView(image);
                loadStoryImage(image, chapter.image, 360);
            }
            TextView body = storyLine(chapter.body, 15f, R.color.cream);
            body.setLineSpacing(dp(6), 1f);
            content.addView(body);
        }

        if (!story.lessons.isEmpty()) {
            content.addView(storySectionHeader("الدروس"));
            for (StoryPoint point : story.lessons) {
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                itemParams.setMargins(0, 0, 0, dp(12));
                item.setLayoutParams(itemParams);
                if (!point.title.isEmpty()) {
                    TextView heading = storyLine(point.title, 14f, R.color.gold_accent);
                    heading.setTypeface(null, Typeface.BOLD);
                    item.addView(heading);
                }
                TextView text = storyLine(point.text, 14f, R.color.cream);
                text.setLineSpacing(dp(4), 1f);
                item.addView(text);
                if (!point.reference.isEmpty()) {
                    item.addView(storyLine(point.reference, 11f, R.color.sage_dim));
                }
                content.addView(item);
            }
        }

        if (!story.events.isEmpty()) {
            content.addView(storySectionHeader("المواقف"));
            for (StoryPoint point : story.events) {
                TextView line = storyLine("• " + point.text
                        + (point.reference.isEmpty() ? "" : " (" + point.reference + ")"),
                        14f, R.color.sage);
                line.setLineSpacing(dp(4), 1f);
                LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lineParams.setMargins(0, 0, 0, dp(6));
                line.setLayoutParams(lineParams);
                content.addView(line);
            }
        }

        // Both blocks below are longer than the story itself, so they open closed.
        if (!story.sources.isEmpty()) {
            content.addView(collapsibleBlock(content, "المصادر والنصوص", () -> {
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                if (!story.sourcesNote.isEmpty()) {
                    TextView note = storyLine(story.sourcesNote, 12f, R.color.sage);
                    note.setLineSpacing(dp(3), 1f);
                    box.addView(note);
                }
                for (StorySource source : story.sources) {
                    TextView label = storyLine(source.label, 13f, R.color.gold_accent);
                    label.setTypeface(null, Typeface.BOLD);
                    LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    labelParams.setMargins(0, dp(10), 0, dp(4));
                    label.setLayoutParams(labelParams);
                    box.addView(label);
                    TextView quote = storyLine(source.quote, 13f, R.color.cream);
                    quote.setLineSpacing(dp(4), 1f);
                    box.addView(quote);
                    if (!source.reference.isEmpty()) {
                        box.addView(storyLine(source.reference, 11f, R.color.sage_dim));
                    }
                }
                for (String line : sourceCardLines(story)) {
                    TextView card = storyLine(line, 11f, R.color.sage_dim);
                    card.setLineSpacing(dp(3), 1f);
                    box.addView(card);
                }
                return box;
            }));
        }

        if (!story.review.isEmpty()) {
            content.addView(collapsibleBlock(content, "تحتاج مراجعة", () -> {
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                for (StoryPoint point : story.review) {
                    LinearLayout item = new LinearLayout(this);
                    item.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    itemParams.setMargins(0, 0, 0, dp(10));
                    item.setLayoutParams(itemParams);
                    if (!point.title.isEmpty()) {
                        TextView heading = storyLine(point.title, 13f, R.color.gold_accent);
                        heading.setTypeface(null, Typeface.BOLD);
                        item.addView(heading);
                    }
                    TextView text = storyLine(point.text, 13f, R.color.cream);
                    text.setLineSpacing(dp(4), 1f);
                    item.addView(text);
                    box.addView(item);
                }
                return box;
            }));
        }

        setScreen(view);
    }

    /** A heading that opens and closes the block under it; closed until it is tapped. */
    private View collapsibleBlock(LinearLayout parent, String title, java.util.concurrent.Callable<View> body) {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wrapperParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wrapperParams.setMargins(0, dp(6), 0, dp(6));
        wrapper.setLayoutParams(wrapperParams);

        TextView header = new TextView(this);
        header.setText("▸ " + title);
        header.setTextSize(15f);
        header.setTypeface(null, Typeface.BOLD);
        header.setTextColor(resColor(R.color.gold_bright));
        header.setPadding(0, dp(10), 0, dp(10));
        wrapper.addView(header);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setVisibility(View.GONE);
        wrapper.addView(container);

        header.setOnClickListener(v -> {
            if (container.getVisibility() == View.VISIBLE) {
                container.setVisibility(View.GONE);
                header.setText("▸ " + title);
                return;
            }
            if (container.getChildCount() == 0) {
                try {
                    container.addView(body.call());
                } catch (Exception e) {
                    Log.d(TAG, "story block " + title + ": " + e.getMessage());
                }
            }
            container.setVisibility(View.VISIBLE);
            header.setText("▾ " + title);
        });
        return wrapper;
    }

    /** The book card of the sample, so the edition and the Shamela id travel with every story. */
    private List<String> sourceCardLines(Story story) {
        if (story != null && !story.sourceCard.isEmpty()) {
            return story.sourceCard;
        }
        List<String> lines = new ArrayList<>();
        try {
            JSONObject card = new JSONObject(new String(
                    readAsset(getAssets(), "stories/source_card.json"), StandardCharsets.UTF_8));
            String[] keys = {"book", "edition", "digitalCopy", "verification", "documentation"};
            String[] labels = {"الكتاب", "الطبعة", "النص الرقمي", "التحقق", "التوثيق"};
            for (int i = 0; i < keys.length; i++) {
                String value = card.optString(keys[i]);
                if (!value.isEmpty()) {
                    lines.add(labels[i] + ": " + value);
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "story source card: " + e.getMessage());
        }
        return lines;
    }

    private TextView storyLine(String text, float size, int colorRes) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(resColor(colorRes));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(4));
        view.setLayoutParams(params);
        return view;
    }

    /** Decodes off the UI thread and sets the picture when it is ready. */
    private void loadStoryImage(final ImageView view, final String path, final int widthDp) {
        final int target = dp(widthDp);
        new Thread(() -> {
            final Bitmap bitmap = decodeStoryImage(path, target);
            runOnUiThread(() -> {
                if (bitmap == null) {
                    view.setVisibility(View.GONE);
                } else {
                    view.setImageBitmap(bitmap);
                }
            });
        }).start();
    }

    private Bitmap decodeStoryImage(String path, int targetWidth) {
        String key = path + "@" + targetWidth;
        Bitmap cached = storyImages.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            byte[] data = readAllBytes(getAssets().open(path));
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int sample = 1;
            while (bounds.outWidth > 0 && bounds.outWidth / (sample * 2) >= targetWidth) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (bitmap != null) {
                storyImages.put(key, bitmap);
            }
            return bitmap;
        } catch (Exception e) {
            Log.d(TAG, "story image " + path + ": " + e.getMessage());
            return null;
        }
    }

    // -------------------------------------------------------- tafsir library

    /** One tafsir the app can fetch after install: what the library lists and shows. */
    static class TafsirEdition {
        final String id;
        final String nameAr;
        final String authorAr;
        final long bytes;
        final String note;

        TafsirEdition(String id, String nameAr, String authorAr, long bytes, String note) {
            this.id = id;
            this.nameAr = nameAr;
            this.authorAr = authorAr;
            this.bytes = bytes;
            this.note = note;
        }
    }

    /** The live views of one catalogue row. */
    static class TafsirRow {
        TextView status;
        TextView action;
        ProgressBar progress;
        /** The bar has its own row, so neither end sits under a button. */
        LinearLayout progressRow;
        TextView percent;
        /** The hadith books carry a delete beside the open control; tafsirs do not. */
        TextView delete;
    }

    /**
     * A progress bar that can actually be seen: its own full-width row, a light track, a
     * gold fill and the percentage beside it. Both the hadith books and the tafsirs use it.
     */
    private LinearLayout progressRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setVisibility(View.GONE);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, 0, 0, dp(10));
        row.setLayoutParams(rowParams);

        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressDrawable(ResourcesCompat.getDrawable(getResources(), R.drawable.progress_athr, null));
        bar.setMinimumHeight(dp(10));
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(0, dp(10), 1f);
        bar.setLayoutParams(barParams);
        row.addView(bar);

        TextView percent = new TextView(this);
        percent.setTextSize(12f);
        percent.setTypeface(null, Typeface.BOLD);
        percent.setTextColor(resColor(R.color.gold_bright));
        LinearLayout.LayoutParams percentParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        percentParams.setMargins(dp(10), 0, 0, 0);
        percent.setLayoutParams(percentParams);
        row.addView(percent);

        row.setTag(bar);
        return row;
    }

    /**
     * The tafsirs the app can fetch after install: classical works whose authors died
     * between the third and the eighth Hijri century, so the texts themselves carry no
     * rights. They come from the quranpedia.net dumps as published by spa5k/tafsir_api,
     * whose licence allows use inside apps; the byte counts are the real totals of the
     * 114 sura files, measured against the published tree, not estimates.
     *
     * Left out on purpose: contemporary works that still belong to their authors or
     * publishers (المختصر في التفسير لمركز تفسير، الوسيط لطنطاوي، تفسير ابن عثيمين،
     * التحرير والتنوير لابن عاشور), and every edition above 30 MB so that no single
     * download is a surprise on a phone.
     */
    static final TafsirEdition[] TAFSIR_CATALOG = {
            new TafsirEdition("al-wajiz-wahidi", "الوجيز في تفسير الكتاب العزيز",
                    "الواحدي (ت ٤٦٨هـ)", 965297L, "تراثي"),
            new TafsirEdition("ar-tafsir-al-jalalayn", "تفسير الجلالين",
                    "المحلي والسيوطي (ت ٩١١هـ)", 3081246L, "تراثي"),
            new TafsirEdition("tafsir-al-sam-ani", "تفسير القرآن للسمعاني",
                    "أبو المظفر السمعاني (ت ٤٨٩هـ)", 7666747L, "تراثي"),
            new TafsirEdition("tafsir-al-nasafi", "مدارك التنزيل وحقائق التأويل",
                    "النسفي (ت ٧١٠هـ)", 7971239L, "تراثي"),
            new TafsirEdition("tafsir-al-baydawi", "أنوار التنزيل وأسرار التأويل",
                    "البيضاوي (ت ٦٨٥هـ)", 8996039L, "تراثي"),
            new TafsirEdition("tafsir-ibn-juzay", "التسهيل لعلوم التنزيل",
                    "ابن جزي (ت ٧٤١هـ)", 9387897L, "تراثي"),
            new TafsirEdition("ar-tafsir-al-jami-al-wajiz", "الجامع الوجيز",
                    "د. أيمن فتحي عامر", 9798017L, "CC BY-ND 4.0"),
            new TafsirEdition("tafsir-ibn-abi-hatim", "تفسير ابن أبي حاتم",
                    "ابن أبي حاتم الرازي (ت ٣٢٧هـ)", 10849975L, "تراثي"),
            new TafsirEdition("al-kashshaf-al-zamakhshari", "الكشاف عن حقائق التنزيل",
                    "الزمخشري (ت ٥٣٨هـ)", 28492242L, "تراثي"),
            new TafsirEdition("tafsir-al-mawardi", "النكت والعيون",
                    "الماوردي (ت ٤٥٠هـ)", 31273768L, "تراثي"),
    };

    private int resColor(int id) {
        return ResourcesCompat.getColor(getResources(), id, null);
    }

    /** Where a downloaded tafsir lives: the app's own files directory, never the SD card. */
    private File tafsirDir(String id) {
        return new File(new File(getFilesDir(), "tafsir"), id);
    }

    private static long dirBytes(File dir) {
        long total = 0;
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        for (File file : files) {
            total += file.isFile() ? file.length() : dirBytes(file);
        }
        return total;
    }

    private static int surahFiles(File dir) {
        int count = 0;
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        for (File file : files) {
            if (file.isFile() && file.getName().endsWith(".jsonl.gz") && file.length() > 0) {
                count++;
            }
        }
        return count;
    }

    private static boolean deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        return file.delete();
    }

    /** A size the way a phone shows it: tenths of a megabyte, in Arabic digits. */
    private String sizeText(long bytes) {
        if (bytes < 1048576L) {
            return arabic((int) Math.max(1, Math.round(bytes / 1024.0))) + " ك.ب";
        }
        long tenths = Math.round(bytes * 10.0 / 1048576.0);
        return arabic((int) (tenths / 10)) + "٫" + arabic((int) (tenths % 10)) + " م.ب";
    }

    private void showTafsirLibrary() {
        Log.d(TAG, "tafsir library open");
        exitFullScreen();
        View view = inflate(R.layout.screen_tafsir_library);
        view.findViewById(R.id.tafsir_library_back).setOnClickListener(v -> showHome());
        LinearLayout content = view.findViewById(R.id.tafsir_library_content);
        tafsirRows.clear();
        for (TafsirEdition edition : TAFSIR_CATALOG) {
            content.addView(tafsirRowView(edition));
        }
        TextView footer = new TextView(this);
        footer.setText("التفاسير تُنزَّل من tafsir_api (spa5k/tafsir_api) بنصوص من "
                + "quranpedia.net، وتُحفظ داخل التطبيق فتعمل بعد ذلك بلا إنترنت.");
        footer.setTextSize(11f);
        footer.setTextColor(resColor(R.color.sage_dim));
        footer.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerParams.setMargins(0, dp(6), 0, dp(10));
        footer.setLayoutParams(footerParams);
        content.addView(footer);
        setScreen(view);
    }

    private View tafsirRowView(TafsirEdition edition) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundColor(resColor(R.color.card));
        int pad = dp(14);
        row.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, 0, 0, dp(10));
        row.setLayoutParams(rowParams);

        TextView name = new TextView(this);
        name.setText(edition.nameAr);
        name.setTextSize(15f);
        name.setTypeface(null, Typeface.BOLD);
        name.setTextColor(resColor(R.color.cream));
        row.addView(name);

        TextView meta = new TextView(this);
        meta.setText(edition.authorAr + " · " + sizeText(edition.bytes) + " · " + edition.note);
        meta.setTextSize(12f);
        meta.setTextColor(resColor(R.color.sage));
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaParams.setMargins(0, dp(4), 0, dp(10));
        meta.setLayoutParams(metaParams);
        row.addView(meta);

        LinearLayout progressRow = progressRow();
        row.addView(progressRow);
        ProgressBar progress = (ProgressBar) progressRow.getTag();

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        TextView action = new TextView(this);
        action.setTextSize(13f);
        action.setGravity(Gravity.CENTER);
        action.setPadding(dp(16), dp(8), dp(16), dp(8));
        actions.addView(action);

        TextView status = new TextView(this);
        status.setTextSize(12f);
        status.setTextColor(resColor(R.color.sage));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusParams.setMargins(dp(12), 0, 0, 0);
        status.setLayoutParams(statusParams);
        actions.addView(status);

        row.addView(actions);

        TafsirRow holder = new TafsirRow();
        holder.status = status;
        holder.action = action;
        holder.progress = progress;
        holder.progressRow = progressRow;
        holder.percent = (TextView) progressRow.getChildAt(1);
        tafsirRows.put(edition.id, holder);
        action.setOnClickListener(v -> onTafsirAction(edition));
        applyTafsirRowState(edition);
        return row;
    }

    /** One place decides what a row says and offers: the state is read, never guessed. */
    private void applyTafsirRowState(TafsirEdition edition) {
        TafsirRow row = tafsirRows.get(edition.id);
        if (row == null) {
            return;
        }
        boolean running = tafsirDownload != null && edition.id.equals(tafsirDownload.edition.id);
        File dir = tafsirDir(edition.id);
        int have = surahFiles(dir);
        if (running) {
            row.action.setText("إلغاء");
            row.action.setBackgroundResource(R.drawable.bg_library_button_alt);
            row.action.setTextColor(resColor(R.color.green_dark));
            row.progressRow.setVisibility(View.VISIBLE);
            row.status.setVisibility(View.VISIBLE);
            row.status.setText(arabic(Math.max(1, row.progress.getProgress())) + " / ١١٤");
            return;
        }
        row.progressRow.setVisibility(View.GONE);
        row.status.setVisibility(View.VISIBLE);
        if (db.installedTafsirIds().contains(edition.id)) {
            row.action.setText("حذف");
            row.action.setBackgroundResource(R.drawable.bg_library_button_alt);
            row.action.setTextColor(resColor(R.color.green_dark));
            row.status.setText("مُحمّل · " + sizeText(dirBytes(dir)));
        } else if (have > 0) {
            row.action.setText("متابعة التحميل");
            row.action.setBackgroundResource(R.drawable.bg_library_button);
            row.action.setTextColor(resColor(R.color.white));
            row.status.setText("نُزّلت " + arabic(have) + " سورة من ١١٤");
        } else {
            row.action.setText("تحميل");
            row.action.setBackgroundResource(R.drawable.bg_library_button);
            row.action.setTextColor(resColor(R.color.white));
            row.status.setText("غير مُحمّل");
        }
    }

    private void onTafsirAction(TafsirEdition edition) {
        if (tafsirDownload != null && edition.id.equals(tafsirDownload.edition.id)) {
            tafsirDownload.cancel();
            return;
        }
        if (db.installedTafsirIds().contains(edition.id)) {
            deleteTafsir(edition);
            return;
        }
        startTafsirDownload(edition);
    }

    private void deleteTafsir(TafsirEdition edition) {
        deleteTree(tafsirDir(edition.id));
        db.removeInstalledTafsir(edition.id);
        tafsirCache.clear();
        reloadTafsirSources();
        applyTafsirRowState(edition);
        toast("حُذف " + edition.nameAr);
    }

    private void startTafsirDownload(TafsirEdition edition) {
        if (tafsirDownload != null) {
            toast("انتظر انتهاء التحميل الحالي");
            return;
        }
        tafsirDownload = new TafsirDownload(edition);
        tafsirDownload.start();
        applyTafsirRowState(edition);
    }

    private void reloadTafsirSources() {
        List<TafsirSource> sources = db.tafsirSources();
        tafsirSources.clear();
        tafsirSources.addAll(sources);
    }

    /**
     * One sura of one tafsir, as the source publishes it: a JSON array of
     * {"text","ayah","surah"}. jsDelivr first, then the same files without a pinned tag,
     * so a moved tag does not turn into a failed download.
     */
    private byte[] fetchTafsirSurah(String id, int sura) throws IOException {
        String[] urls = {
                "https://cdn.jsdelivr.net/gh/spa5k/tafsir_api@v1.4.1/tafsir/" + id + "/" + sura + ".json",
                "https://cdn.jsdelivr.net/gh/spa5k/tafsir_api/tafsir/" + id + "/" + sura + ".json",
        };
        IOException last = null;
        for (String url : urls) {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(25000);
                connection.setRequestProperty("User-Agent", "Athr/1.0");
                int code = connection.getResponseCode();
                if (code != 200) {
                    throw new IOException("HTTP " + code);
                }
                return readAllBytes(connection.getInputStream());
            } catch (IOException e) {
                last = e;
                Log.d(TAG, "tafsir fetch " + url + ": " + e.getMessage());
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
        throw last == null ? new IOException("لا مصدر") : last;
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /**
     * Writes one sura as the same gzipped JSONL pack the bundled tafsirs use, so a
     * downloaded tafsir is read by exactly the same code path as a shipped one.
     */
    private static void writeTafsirPack(File target, JSONArray rows) throws IOException {
        File temp = new File(target.getParentFile(), target.getName() + ".part");
        try (Writer writer = new BufferedWriter(new OutputStreamWriter(
                new GZIPOutputStream(new FileOutputStream(temp)), StandardCharsets.UTF_8))) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) {
                    continue;
                }
                JSONArray line = new JSONArray();
                line.put(row.optInt("ayah"));
                line.put(row.optString("text"));
                writer.write(line.toString());
                writer.write("\n");
            }
        }
        if (!temp.renameTo(target)) {
            throw new IOException("تعذّر حفظ " + target.getName());
        }
    }

    /** Downloads one tafsir sura by sura, and can be cancelled between two of them. */
    private class TafsirDownload extends Thread {

        final TafsirEdition edition;
        private volatile boolean cancelled;

        TafsirDownload(TafsirEdition edition) {
            super("tafsir-download");
            this.edition = edition;
        }

        void cancel() {
            cancelled = true;
            toast("جارٍ الإلغاء…");
        }

        @Override
        public void run() {
            File dir = tafsirDir(edition.id);
            if (!dir.exists() && !dir.mkdirs()) {
                finish(false, "تعذّر إنشاء مجلد التحميل");
                return;
            }
            for (int sura = 1; sura <= 114; sura++) {
                if (cancelled) {
                    finish(false, "أُلغي التحميل");
                    return;
                }
                File target = new File(dir, sura + ".jsonl.gz");
                if (target.exists() && target.length() > 0) {
                    continue;
                }
                try {
                    byte[] body = fetchTafsirSurah(edition.id, sura);
                    writeTafsirPack(target, new JSONArray(new String(body, StandardCharsets.UTF_8)));
                } catch (Exception e) {
                    Log.d(TAG, "tafsir download " + edition.id + " sura " + sura + ": " + e);
                    finish(false, "توقف التحميل عند سورة " + arabic(sura));
                    return;
                }
                progress(sura, dirBytes(dir));
            }
            finish(true, null);
        }

        private void progress(int sura, long bytes) {
            runOnUiThread(() -> {
                TafsirRow row = tafsirRows.get(edition.id);
                if (row == null) {
                    return;
                }
                row.progress.setProgress(sura * 100 / 114);
                row.percent.setText(arabic(sura * 100 / 114) + "٪");
                row.status.setText(arabic(sura) + " / ١١٤ · " + sizeText(bytes));
            });
        }

        private void finish(boolean complete, String message) {
            runOnUiThread(() -> {
                if (tafsirDownload == this) {
                    tafsirDownload = null;
                }
                if (complete) {
                    db.addInstalledTafsir(edition.id, edition.nameAr, edition.authorAr,
                            dirBytes(tafsirDir(edition.id)));
                    tafsirCache.clear();
                    reloadTafsirSources();
                    toast("تم تحميل " + edition.nameAr);
                } else if (message != null) {
                    toast(message);
                }
                applyTafsirRowState(edition);
            });
        }
    }

    // ----------------------------------------------------------------- about

    private void showAbout() {
        exitFullScreen();
        View view = inflate(R.layout.screen_about);
        view.findViewById(R.id.about_back).setOnClickListener(v -> showHome());
        LinearLayout content = view.findViewById(R.id.about_content);

        addAboutSection(content, "أثر — الإصدار ١٫٠",
                "مصحف كامل بقراءة حفص عن عاصم، بالتجويد الملوّن دائما، وستة تفاسير، "
                        + "وكل البيانات مضمّنة داخل التطبيق: لا يحتاج إنترنت للقراءة ولا للتفسير.");
        addAboutSection(content, "نص المصحف والتجويد",
                "نص عثماني من quran-ws/quran-tajweed (إصدار 0.5.0) مع ١٧٨٬٦١٦ موضعا "
                        + "لأحكام التجويد مراجعة من مختصين، وبيانات الصفحات والأجزاء والأحزاب "
                        + "من quran-ws/quran-text. الترخيص CC BY 4.0.");
        addAboutSection(content, "الخط",
                "خط مجمع الملك فهد لطباعة المصحف الشريف — Uthmanic Hafs v3.0، "
                        + "والمنشور للاستخدام المجاني في البرامج والمواقع.");
        addAboutSection(content, "التفاسير الستة",
                "ابن كثير، الطبري، القرطبي، السعدي، الميسر، البغوي — نصوص كاملة من "
                        + "tafsir_api (v1.4.1) التي تجمعها من qul.tarteel.ai. "
                        + "النصوص لمالكيها، وترخيص الكود لا يغطيها.");
        addAboutSection(content, "تفاسير إضافية",
                "عشرة تفاسير تراثية يمكن تنزيلها من داخل التطبيق: الجلالين، البيضاوي، النسفي، "
                        + "ابن جزي، السمعاني، الواحدي، ابن أبي حاتم، الزمخشري، الماوردي، "
                        + "والجامع الوجيز. النصوص من tafsir_api (spa5k/tafsir_api) بنسخة "
                        + "quranpedia.net، ورخصتها تسمح بالاستخدام داخل التطبيقات. "
                        + "التنزيل يبقى داخل التطبيق ويعمل بعدها بلا إنترنت.");
        TextView library = new TextView(this);
        library.setText("المزيد من التفاسير ›");
        library.setTextSize(15f);
        library.setTypeface(null, Typeface.BOLD);
        library.setTextColor(ResourcesCompat.getColor(getResources(), R.color.gold_bright, null));
        LinearLayout.LayoutParams libraryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        libraryParams.setMargins(0, 0, 0, dp(18));
        library.setLayoutParams(libraryParams);
        library.setOnClickListener(v -> showTafsirLibrary());
        content.addView(library);

        addAboutSection(content, "الأحاديث",
                "الكتب الستة: البخاري، مسلم، أبو داود، الترمذي، النسائي، ابن ماجه، "
                        + "ومعها الأربعون النووية والقدسية والدهلوية. "
                        + "النصوص من hadith-api (fawazahmed0) بترخيص Unlicense، وتُنزَّل عند "
                        + "الطلب وتُحفظ داخل التطبيق. الدرجة منسوبة لمن صحّحها كما وردت في "
                        + "المصدر، وعناوين الكتب من hadith-json (AhmedBaset).");
        addAboutSection(content, "شرح الأحاديث والفوائد",
                "الشرح والفوائد في «الموسوعة الحديثية» من hadeethenc.com، تُنزَّل من الموسوعة "
                        + "وتُحفظ داخل التطبيق، وحديث اليوم منها. والمحتوى مجاني للاستخدام "
                        + "مع نسبة النص إلى الموسوعة كما تشترط شروطها.");
        addAboutSection(content, "شروح الأحاديث",
                "أربعة شروح يمكن تنزيلها من داخل التطبيق: فتح الباري لابن حجر على البخاري، "
                        + "وعون المعبود للعظيم آبادي على أبي داود، وتحفة الأحوذي للمباركفوري "
                        + "على الترمذي، وحاشية السندي على ابن ماجه. النصوص من mishkat-data "
                        + "(msh3ban74) المنقولة من المكتبة الشاملة، ومؤلّفوها متقدمون مات "
                        + "آخرهم سنة ١٣٥٣هـ، ولا يذكر المستودع رخصة للنصوص. وليس فيها شرح "
                        + "لصحيح مسلم ولا للنسائي: الأول يرقّم مسلماً بوحدات مدموجة لا بأرقام "
                        + "الأحاديث، والثاني حواشيه على الأبواب لا على الحديث نفسه.");
        addAboutSection(content, "الأذان",
                "التطبيق يضم أذانا افتراضيا واحدا يعمل بلا إنترنت ولا تحميل، وبقية التسجيلات "
                        + "تُنزَّل من مصادرها عند اختيارها وتُحفظ على الجهاز. والتسجيلات ملك "
                        + "لأصحابها، ولو نُشر التطبيق على متجر لاحقا احتاجت ترخيصا منهم.");
        addAboutSection(content, "ما لم يُبنَ بعد",
                "التنقل بالجزء والحزب والصفحة، خريطة صفحات المصحف، الصوت والتزامن مع "
                        + "التلاوة، أسباب النزول، معاني الكلمات، البحث.");

        setScreen(view);
    }

    private void addAboutSection(LinearLayout parent, String title, String body) {
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextSize(15f);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(ResourcesCompat.getColor(getResources(), R.color.gold_accent, null));
        parent.addView(heading);

        TextView text = new TextView(this);
        text.setText(body);
        text.setTextSize(14f);
        text.setLineSpacing(dp(4), 1f);
        text.setTextColor(ResourcesCompat.getColor(getResources(), R.color.sage, null));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(6), 0, dp(18));
        text.setLayoutParams(params);
        parent.addView(text);
    }

    // ------------------------------------------------------------ callbacks

    @Override
    public void onTafsir(Ayah ayah) {
        showTafsir(ayah.sura, ayah.ayah);
    }

    @Override
    public void onToggleBookmark(Ayah ayah, int position) {
        boolean saved = db.toggleBookmark(ayah.sura, ayah.ayah, 0);
        if (currentAdapter != null) {
            currentAdapter.setBookmarked(ayah.ayah, saved);
            currentAdapter.notifyItemChanged(position);
        }
        toast(saved ? "حُفظت الآية" : "أُزيلت من العلامات");
    }

    @Override
    public void onCopy(Ayah ayah) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("آية",
                    ayah.text + "\n\nسورة " + db.suraName(ayah.sura) + " — الآية " + arabic(ayah.ayah)));
        }
        toast("نُسخت الآية");
    }

    @Override
    public void onShare(Ayah ayah) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT,
                ayah.text + "\n\nسورة " + db.suraName(ayah.sura) + " — الآية " + arabic(ayah.ayah));
        startActivity(Intent.createChooser(intent, "مشاركة الآية"));
    }

    // -------------------------------------------------------------- helpers

    private void savePosition(int sura, int ayah) {
        if (ayah == lastSavedAyah) {
            return;
        }
        lastSavedAyah = ayah;
        saveTrackPosition(activeReadingTrack, sura, ayah, 0);
    }

    private void comingSoon(String label) {
        Snackbar.make(findViewById(R.id.root), "«" + label + "» قريبًا", Snackbar.LENGTH_SHORT).show();
    }

    private void toast(String text) {
        Snackbar.make(findViewById(R.id.root), text, Snackbar.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private BufferedReader openGzip(String assetPath) throws IOException {
        return openAssetReader(getAssets(), assetPath);
    }

    // aapt2 may unpack a .gz asset and drop the suffix inside the APK, and on some
    // toolchains it keeps the name and leaves the bytes compressed. So: try the name,
    // then the name without .gz, and decide by the gzip magic bytes rather than by
    // the file name.
    static BufferedReader openAssetReader(AssetManager assets, String assetPath) throws IOException {
        InputStream raw = null;
        for (String candidate : assetCandidates(assets, assetPath)) {
            try {
                raw = assets.open(candidate);
                if (!candidate.equals(assetPath)) {
                    Log.d(TAG, "asset " + assetPath + " opened as " + candidate);
                }
                break;
            } catch (IOException missing) {
                raw = null;
            }
        }
        if (raw == null) {
            Log.w(TAG, "asset missing: " + assetPath);
            throw new FileNotFoundException(assetPath);
        }
        BufferedInputStream in = new BufferedInputStream(raw, 8192);
        in.mark(2);
        int first = in.read();
        int second = in.read();
        in.reset();
        boolean gzip = (first & 0xff) == 0x1f && (second & 0xff) == 0x8b;
        return new BufferedReader(new InputStreamReader(
                gzip ? new GZIPInputStream(in, 8192) : in, "UTF-8"));
    }

    /** Cheap existence check: opens the asset and closes it, without reading it. */
    static boolean assetPresent(AssetManager assets, String path) {
        for (String candidate : assetCandidates(assets, path)) {
            try (InputStream in = assets.open(candidate)) {
                return true;
            } catch (IOException missing) {
                // try the next candidate
            }
        }
        return false;
    }

    /**
     * Reads an asset whatever aapt2 did to its name. The toolchain may drop the .gz
     * suffix inside the APK, or keep the suffix, or rename the entry, so the name is
     * never trusted: every candidate that could be this asset is tried in turn.
     */
    static byte[] readAsset(AssetManager assets, String assetPath) {
        for (String candidate : assetCandidates(assets, assetPath)) {
            byte[] data = readAssetExactly(assets, candidate);
            if (data != null) {
                if (!candidate.equals(assetPath)) {
                    Log.d(TAG, "asset " + assetPath + " opened as " + candidate);
                }
                return data;
            }
        }
        Log.w(TAG, "asset missing: " + assetPath);
        return null;
    }

    private static byte[] readAssetExactly(AssetManager assets, String assetPath) {
        try (InputStream in = assets.open(assetPath);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (IOException missing) {
            return null;
        }
    }

    /** The exact name, the name without .gz, then anything in the folder with that stem. */
    static List<String> assetCandidates(AssetManager assets, String assetPath) {
        List<String> candidates = new ArrayList<>(4);
        candidates.add(assetPath);
        String base = assetPath;
        while (base.endsWith(".gz")) {
            base = base.substring(0, base.length() - 3);
            if (!candidates.contains(base)) {
                candidates.add(base);
            }
        }
        int slash = assetPath.lastIndexOf('/');
        String folder = slash > 0 ? assetPath.substring(0, slash) : "";
        String name = slash > 0 ? assetPath.substring(slash + 1) : assetPath;
        String stem = name;
        while (true) {
            int dot = stem.lastIndexOf('.');
            if (dot <= 0) {
                break;
            }
            stem = stem.substring(0, dot);
        }
        try {
            String[] entries = assets.list(folder);
            if (entries != null) {
                for (String entry : entries) {
                    if (entry.equals(stem) || entry.startsWith(stem + ".")) {
                        String candidate = folder.isEmpty() ? entry : folder + "/" + entry;
                        if (!candidates.contains(candidate)) {
                            candidates.add(candidate);
                        }
                    }
                }
            }
        } catch (IOException ignored) {
            // no listing: the name candidates above still stand
        }
        return candidates;
    }

    static String arabic(int value) {
        String digits = String.valueOf(value);
        StringBuilder out = new StringBuilder(digits.length());
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            out.append(c >= '0' && c <= '9' ? (char) ('٠' + (c - '0')) : c);
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- models

    static class Sura {
        int id;
        String nameAr;
        int ayahCount;
        String revelation;
        boolean hasBasmalah;
    }

    static class Ayah {
        int id;
        int sura;
        int ayah;
        int juz;
        int hizb;
        int page;
        boolean sajda;
        String tajweed;
        String text;
    }

    /** One word gloss, as one book gives it, for a span of words in an ayah. */
    static class WordMeaning {
        int bookId;
        String bookName;
        String meaning;
        int from;
        int to;
    }

    /** One sabab al-nuzul report for an ayah, as one book tells it. */
    static class Asbab {
        int bookId;
        String bookName;
        String text;
    }

    static class TajweedClass {
        int id;
        String nameAr;
        String color;
    }

    static class TafsirSource {
        String id;
        String nameAr;
    }

    private static class ReaderLayoutManager extends LinearLayoutManager {
        ReaderLayoutManager(Context context) {
            super(context, LinearLayoutManager.HORIZONTAL, false);
        }

        @Override
        protected void calculateExtraLayoutSpace(RecyclerView.State state,
                                                 int[] extraLayoutSpace) {
            super.calculateExtraLayoutSpace(state, extraLayoutSpace);
            // Page items are viewport-wide, so this lays out two full pages on both sides.
            int viewportWidth = Math.max(0,
                    getWidth() - getPaddingLeft() - getPaddingRight());
            int preloadWidth = viewportWidth * 2;
            extraLayoutSpace[0] = preloadWidth;
            extraLayoutSpace[1] = preloadWidth;
        }
    }

    // ------------------------------------------------------------- page rows

    static class PageAdapter extends RecyclerView.Adapter<PageAdapter.VH> {

        private final DbHelper db;
        private final Map<Integer, Integer> colors;
        private final Typeface typeface;
        private final PageActions actions;
        private final RecyclerView list;
        private final Tasmee3 tasmee3;
        /** ayah text split into words, keyed "sura:ayah"; the count the data uses. */
        private final Map<String, String[]> ayahWordCache = new HashMap<>();
        private final Map<Integer, PageData> pageDataCache = new HashMap<>();
        private final Map<Integer, JSONArray> pageSlotsCache = new HashMap<>();
        private final Map<Integer, Set<Integer>> bookmarkedAyahCache = new HashMap<>();
        private final Map<Long, PageTypographyResult> typographyCache = new HashMap<>();
        private final LruCache<Integer, VH.Line[]> pageLineCache = new LruCache<>(6);

        private int playingSura;
        private int playingAyah;
        private int playingPage;
        private int layerCenterPage = 1;

        /** Marks the ayah being recited and repaints only the pages that changed. */
        void setPlaying(int sura, int ayah, int page) {
            int previous = playingPage;
            playingSura = sura;
            playingAyah = ayah;
            playingPage = page;
            if (previous > 0 && previous != page) {
                notifyItemChanged(previous - 1);
            }
            if (page > 0) {
                notifyItemChanged(page - 1);
            }
        }

        void clearPlaying() {
            int previous = playingPage;
            playingSura = 0;
            playingAyah = 0;
            playingPage = 0;
            if (previous > 0) {
                notifyItemChanged(previous - 1);
            }
        }

        /** After a page turn the adapter is new; keep the marker without a repaint. */
        void restorePlaying(int sura, int ayah) {
            playingSura = sura;
            playingAyah = ayah;
            playingPage = 0;
            if (sura != 0) {
                Ayah playing = db.ayah(sura, ayah);
                if (playing != null) {
                    playingPage = playing.page;
                }
            }
        }

        PageAdapter(DbHelper db, Map<Integer, Integer> colors, Typeface typeface,
                    PageActions actions, RecyclerView list, Tasmee3 tasmee3) {
            this.db = db;
            this.colors = colors;
            this.typeface = typeface;
            this.actions = actions;
            this.list = list;
            this.tasmee3 = tasmee3;
        }

        /** Keep hardware textures only for the current page and its two neighbors each way. */
        void setLayerCenterPage(int page) {
            if (page < 1 || page > getItemCount() || layerCenterPage == page) {
                return;
            }
            layerCenterPage = page;
            for (int i = 0; i < list.getChildCount(); i++) {
                RecyclerView.ViewHolder childHolder = list.getChildViewHolder(list.getChildAt(i));
                if (childHolder instanceof VH) {
                    updatePageLayer((VH) childHolder);
                }
            }
        }

        private void updatePageLayer(VH holder) {
            int position = holder.getBindingAdapterPosition();
            boolean inWindow = position != RecyclerView.NO_POSITION
                    && Math.abs(position + 1 - layerCenterPage) <= 2;
            holder.pageFrame.setLayerType(inWindow
                    ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE, null);
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_page, parent, false);
            return new VH(view);
        }

        @Override
        public void onViewAttachedToWindow(@NonNull VH holder) {
            super.onViewAttachedToWindow(holder);
            // Child invalidations and layout changes automatically refresh the cached layer.
            updatePageLayer(holder);
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull VH holder) {
            // Drop textures for detached or out-of-window pages to cap GPU cache memory.
            holder.pageFrame.setLayerType(View.LAYER_TYPE_NONE, null);
            super.onViewDetachedFromWindow(holder);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            int pageNumber = position + 1;
            PageData data = pageDataCache.get(pageNumber);
            if (data == null) {
                data = db.page(pageNumber);
                if (data != null) {
                    pageDataCache.put(pageNumber, data);
                }
            }
            if (data == null) {
                return;
            }
            JSONArray slots = pageSlotsCache.get(pageNumber);
            if (slots == null) {
                try {
                    slots = new JSONArray(data.slotsJson);
                    pageSlotsCache.put(pageNumber, slots);
                } catch (Exception broken) {
                    return;
                }
            }
            holder.bind(data, slots, pageLineCache, colors, typeface, actions, db, ayahWordCache,
                    bookmarkedAyahCache, typographyCache,
                    playingSura, playingAyah, tasmee3);
        }

        void invalidateBookmarkContent() {
            bookmarkedAyahCache.clear();
            typographyCache.clear();
            pageLineCache.evictAll();
        }

        static class PageTypographyResult {
            final int childCount;
            final float sizePx;
            final float[] letterSpacings;
            final int[][] wordSpaceStarts;
            final ScaleXSpan[][] wordSpaceSpans;

            PageTypographyResult(int childCount, float sizePx,
                                 float[] letterSpacings, int[][] wordSpaceStarts,
                                 ScaleXSpan[][] wordSpaceSpans) {
                this.childCount = childCount;
                this.sizePx = sizePx;
                this.letterSpacings = letterSpacings;
                this.wordSpaceStarts = wordSpaceStarts;
                this.wordSpaceSpans = wordSpaceSpans;
            }
        }

        @Override
        public int getItemCount() {
            return 604;
        }

        static class VH extends RecyclerView.ViewHolder {

            ViewTreeObserver.OnPreDrawListener pendingTypography;

            private final TextView juz;
            private final TextView sura;
            private final LinearLayout lines;
            private final View pageFrame;
            private final ArrayList<TextView> reusableTextRows = new ArrayList<>();
            private final ArrayList<LinearLayout> reusableBanners = new ArrayList<>();
            private final TextView footerPage;
            private final TextView footerPrev;
            private final TextView footerNext;

            VH(View view) {
                super(view);
                juz = view.findViewById(R.id.page_juz);
                sura = view.findViewById(R.id.page_sura);
                lines = view.findViewById(R.id.page_lines);
                pageFrame = view.findViewById(R.id.page_frame);
                footerPage = view.findViewById(R.id.page_number);
                footerPrev = view.findViewById(R.id.page_prev);
                footerNext = view.findViewById(R.id.page_next);
            }

            void bind(PageData data, JSONArray slots, LruCache<Integer, Line[]> pageLineCache,
                      Map<Integer, Integer> colors, Typeface typeface, PageActions actions,
                      DbHelper db, Map<String, String[]> wordCache,
                      Map<Integer, Set<Integer>> bookmarkedBySura,
                      Map<Long, PageTypographyResult> typographyCache,
                      int playingSura, int playingAyah, Tasmee3 tasmee3) {
                if (data == null || slots == null) {
                    return;
                }
                Context context = itemView.getContext();
                float density = context.getResources().getDisplayMetrics().density;

                juz.setText("الجزء " + MainActivity.arabic(data.juz));
                sura.setText(data.suraName);
                footerPage.setText(MainActivity.arabic(data.page) + " / ٦٠٤");
                footerPrev.setOnClickListener(v -> actions.onPageNavigate(data.page - 1));
                footerNext.setOnClickListener(v -> actions.onPageNavigate(data.page + 1));

                // The lines fill the frame's inner box, so the width they are laid out in
                // and the width they are justified against is one measured value, taken
                // from the line views themselves once the page has been laid out.
                View frame = itemView.findViewById(R.id.page_frame);
                float sizePx = PROVISIONAL_SIZE * density;

                int ink = androidx.core.content.res.ResourcesCompat.getColor(
                        context.getResources(), R.color.ink, null);
                int medallion = androidx.core.content.res.ResourcesCompat.getColor(
                        context.getResources(), R.color.medallion, null);
                int bannerInk = androidx.core.content.res.ResourcesCompat.getColor(
                        context.getResources(), R.color.green_dark, null);

                int ribbonColor = androidx.core.content.res.ResourcesCompat.getColor(
                        context.getResources(), R.color.bookmark_ribbon, null);
                int maskColor = androidx.core.content.res.ResourcesCompat.getColor(
                        context.getResources(), R.color.ink, null);
                int playingColor = androidx.core.content.res.ResourcesCompat.getColor(
                        context.getResources(), R.color.green_soft, null);
                Line[] cachedPageLines = pageLineCache.get(data.page);
                boolean cacheMiss = cachedPageLines == null || cachedPageLines.length != slots.length();
                if (cacheMiss) {
                    cachedPageLines = new Line[slots.length()];
                }
                reusableTextRows.clear();
                reusableBanners.clear();
                for (int i = 0; i < lines.getChildCount(); i++) {
                    View child = lines.getChildAt(i);
                    if (child instanceof TextView) {
                        reusableTextRows.add((TextView) child);
                    } else if (child instanceof LinearLayout) {
                        reusableBanners.add((LinearLayout) child);
                    }
                }
                lines.removeAllViews();
                int textRowIndex = 0;
                int bannerIndex = 0;
                for (int i = 0; i < slots.length(); i++) {
                    JSONArray slot = slots.optJSONArray(i);
                    String kind = slot == null ? "e" : slot.optString(0);
                    TextView row = null;
                    if (!"h".equals(kind)) {
                        row = textRowIndex < reusableTextRows.size()
                                ? reusableTextRows.get(textRowIndex) : new TextView(context);
                        textRowIndex++;
                        row.setLayoutParams(new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                        row.setGravity(android.view.Gravity.CENTER);
                        row.setSingleLine(true);
                        row.setIncludeFontPadding(false);
                        row.setTextColor(ink);
                        row.setOnTouchListener(null);
                        row.setTag(null);
                        row.setLetterSpacing(0f);
                    }

                    if ("t".equals(kind)) {
                        Line baseLine = cachedPageLines[i];
                        if (baseLine == null) {
                            baseLine = buildLine(slot.optString(1), slot.optString(2),
                                    slot.optJSONArray(3), slot.optJSONArray(4), colors, medallion,
                                    sizePx, db, wordCache, bookmarkedBySura, ribbonColor);
                            cachedPageLines[i] = baseLine;
                        }
                        Line line = copyLineForDisplay(baseLine, playingSura, playingAyah,
                                playingColor, tasmee3, maskColor);
                        row.setTypeface(typeface);
                        row.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx);
                        row.setText(line.text, TextView.BufferType.SPANNABLE);
                        row.setTag(line);
                    } else if ("h".equals(kind)) {
                        // The surah banner: a green band across the page with the name on a
                        // lighter cartouche in the middle. The name comes from the page data
                        // and the band fills the same inner width as the text lines, because
                        // it is laid out in the same column they are.
                        LinearLayout band = bannerIndex < reusableBanners.size()
                                ? reusableBanners.get(bannerIndex) : new LinearLayout(context);
                        bannerIndex++;
                        band.setLayoutParams(new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                        band.setOrientation(LinearLayout.HORIZONTAL);
                        band.setGravity(android.view.Gravity.CENTER);
                        band.setBackgroundResource(R.drawable.sura_banner);

                        TextView name;
                        if (band.getChildCount() == 0) {
                            name = new TextView(context);
                            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT);
                            nameParams.topMargin = Math.round(6 * density);
                            nameParams.bottomMargin = Math.round(6 * density);
                            band.addView(name, nameParams);
                        } else {
                            name = (TextView) band.getChildAt(0);
                        }
                        name.setBackgroundResource(R.drawable.sura_cartouche);
                        name.setGravity(android.view.Gravity.CENTER);
                        name.setIncludeFontPadding(false);
                        name.setSingleLine(true);
                        name.setPadding(Math.round(24 * density), 0, Math.round(24 * density), 0);
                        name.setTypeface(typeface, Typeface.BOLD);
                        name.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * density);
                        name.setTextColor(bannerInk);
                        name.setText("سُورَةُ " + slot.optString(1));
                        lines.addView(band);
                        continue;
                    } else if ("b".equals(kind)) {
                        row.setTypeface(typeface);
                        row.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx * 0.85f);
                        row.setText(BASMALA);
                    } else {
                        row.setText("");
                    }
                    lines.addView(row);
                }

                // A line is terminal when no later text line is on the same surah. Headers,
                // basmala rows and empty slots do not count as text lines.
                int nextSura = -1;
                for (int i = lines.getChildCount() - 1; i >= 0; i--) {
                    TextView row = textRow(lines.getChildAt(i));
                    if (row == null || !(row.getTag() instanceof Line)) {
                        continue;
                    }
                    Line line = (Line) row.getTag();
                    if (line.ranges == null || line.ranges.length == 0) {
                        continue;
                    }
                    int firstSura = line.ranges[0][2];
                    int lastSura = line.ranges[line.ranges.length - 1][2];
                    line.terminal = nextSura == -1 || lastSura != nextSura;
                    nextSura = firstSura;
                    if (cacheMiss && cachedPageLines[i] != null) {
                        cachedPageLines[i].terminal = line.terminal;
                    }
                }
                if (cacheMiss) {
                    pageLineCache.put(data.page, cachedPageLines);
                }

                // The exact size and the exact stretch are applied in one pass just before
                // the page is first drawn, when the frame has its real width. Both read the
                // same number: the laid-out width of the line views, which is the frame's
                // inner box.
                final LinearLayout linesRef = lines;
                final View frameRef = frame;
                final Typeface faceRef = typeface;
                final View pageRef = itemView;
                if (pendingTypography != null) {
                    pageRef.getViewTreeObserver().removeOnPreDrawListener(pendingTypography);
                    pendingTypography = null;
                }
                final ViewTreeObserver.OnPreDrawListener[] pending =
                        new ViewTreeObserver.OnPreDrawListener[1];
                pending[0] = new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        ViewTreeObserver observer = pageRef.getViewTreeObserver();
                        if (observer.isAlive()) {
                            observer.removeOnPreDrawListener(this);
                        }
                        pendingTypography = null;
                        // Dropping this frame keeps the provisional size off the screen.
                        return !applyPageTypography(linesRef, frameRef, faceRef,
                                data.page, typographyCache);
                    }
                };
                pendingTypography = pending[0];
                pageRef.getViewTreeObserver().addOnPreDrawListener(pending[0]);
                // If the page is bound while detached, no draw pass is coming; fall back
                // to the next message so the text still gets its real size.
                pageRef.post(new Runnable() {
                    @Override
                    public void run() {
                        if (pendingTypography != pending[0]) {
                            return;
                        }
                        ViewTreeObserver observer = pageRef.getViewTreeObserver();
                        if (observer.isAlive()) {
                            observer.removeOnPreDrawListener(pending[0]);
                        }
                        pendingTypography = null;
                        applyPageTypography(linesRef, frameRef, faceRef,
                                data.page, typographyCache);
                    }
                });
            }

            /** Size used for the first layout, replaced before the page is drawn. */
            static final float PROVISIONAL_SIZE = 16f;

            /** Synthetic emboldening as a fraction of the text size. The KFGQPC Hafs
             * edition ships a single weight, so this A/B variant uses Paint's fake-bold
             * flag rather than stroking every glyph outline. */
            static final float EMBOLDEN = 0.035f;
            /** Enlarge from the page's natural width-fitted base. */
            static final float FONT_SIZE_MULTIPLIER = 1.10f;
            /** Per-word-space expansion is bounded to avoid unnatural gaps. */
            static final float MAX_WORD_SPACE_SCALE = 6.00f;
            /** Positive tracking is only a fallback after word spaces hit their cap. */
            static final float MAX_POSITIVE_LETTER_SPACING = 0.02f;
            /** Keep a visible word gap before using the limited negative tracking fallback. */
            static final float MIN_WORD_SPACE_SCALE = 0.25f;
            /** Negative tracking is a last resort, capped to protect letter shapes. */
            static final float MAX_NEGATIVE_LETTER_SPACING = -0.02f;

            /**
             * Sizes and fits a page once for its measured width, then reuses those values on
             * later binds. The fast path applies cached scales and never builds StaticLayouts.
             */
            static boolean applyPageTypography(LinearLayout lines, View frame, Typeface typeface,
                                               int pageNumber,
                                               Map<Long, PageTypographyResult> cache) {
                if (lines == null || lines.getChildCount() == 0) {
                    return false;
                }
                int width = lines.getChildAt(0).getWidth();
                if (width <= 0) {
                    width = lines.getWidth();
                }
                if (width <= 0 && frame != null) {
                    width = frame.getWidth() - frame.getPaddingLeft() - frame.getPaddingRight();
                }
                if (width <= 0) {
                    return false;
                }

                long key = (((long) pageNumber) << 32) | (width & 0xffffffffL);
                PageTypographyResult cached = cache.get(key);
                if (cached != null && cached.childCount == lines.getChildCount()) {
                    applyCachedTypography(lines, cached);
                    return true;
                }

                float density = lines.getResources().getDisplayMetrics().density;
                float edge = 0.5f * density;
                TextPaint measure = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                measure.setTypeface(typeface);
                measure.setLetterSpacing(0f);
                measure.setStyle(Paint.Style.FILL_AND_STROKE);
                measure.setStrokeJoin(Paint.Join.ROUND);
                measure.setTextSize(100f);
                measure.setStrokeWidth(100f * EMBOLDEN);

                int childCount = lines.getChildCount();
                int[][] spacesByChild = new int[childCount][];
                float[] naturalWidthsAt100 = new float[childCount];
                float widest = 0f;
                for (int i = 0; i < childCount; i++) {
                    TextView row = textRow(lines.getChildAt(i));
                    if (row == null) {
                        continue;
                    }
                    Spannable normalized = prepareWordSpaceSpans(row);
                    spacesByChild[i] = wordSpaceStarts(normalized);
                    float lineWidthAt100 = drawnWidth(normalized, measure, width);
                    naturalWidthsAt100[i] = lineWidthAt100;
                    widest = Math.max(widest, lineWidthAt100);
                }
                if (widest <= 0f) {
                    return false;
                }

                float fittedSizePx = (width - edge) / (widest / 100f + EMBOLDEN);
                fittedSizePx = Math.max(9f * density, Math.min(fittedSizePx, 23f * density));
                float sizePx = Math.max(9f * density,
                        Math.min(fittedSizePx * FONT_SIZE_MULTIPLIER, 23f * density));
                float strokePx = sizePx * EMBOLDEN;
                float target = width - strokePx - edge;
                float[] letterSpacings = new float[childCount];
                ScaleXSpan[][] wordSpaceSpans = new ScaleXSpan[childCount][];
                for (int i = 0; i < childCount; i++) {
                    View child = lines.getChildAt(i);
                    TextView row = textRow(child);
                    if (row == null) {
                        if (child instanceof TextView) {
                            TextView other = (TextView) child;
                            if (BASMALA.contentEquals(other.getText())) {
                                float small = sizePx * 0.85f;
                                other.setTextSize(TypedValue.COMPLEX_UNIT_PX, small);
                                thicken(other, small * EMBOLDEN);
                            }
                        }
                        continue;
                    }
                    if (row.getText().length() == 0) {
                        continue;
                    }
                    row.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx);
                    thicken(row, strokePx);

                    Spannable spacedText = (Spannable) row.getText();
                    int[] wordSpaces = spacesByChild[i] == null
                            ? new int[0] : spacesByChild[i];
                    Line line = (Line) row.getTag();
                    if (line.terminal) {
                        setWordSpaceScale(spacedText, wordSpaces, 1f);
                        row.setLetterSpacing(0f);
                        wordSpaceSpans[i] = new ScaleXSpan[0];
                        continue;
                    }

                    measure.setTextSize(sizePx);
                    measure.setStrokeWidth(strokePx);
                    measure.setLetterSpacing(0f);
                    float natural = naturalWidthsAt100[i] * sizePx / 100f;
                    float perSpace = wordSpaces.length == 0 ? 0f
                            : measure.measureText(" ") * wordSpaces.length;
                    float expanded = natural
                            + perSpace * (MAX_WORD_SPACE_SCALE - 1f);

                    float scale = 1f;
                    float letterSpacing = 0f;
                    float slack = target - natural;
                    if (slack > 0f && perSpace > 0f) {
                        float wantedScale = 1f + slack / perSpace;
                        if (wantedScale <= MAX_WORD_SPACE_SCALE) {
                            scale = Math.max(1f, wantedScale);
                        } else {
                            scale = MAX_WORD_SPACE_SCALE;
                            float remaining = target - expanded;
                            if (remaining > 0f) {
                                setWordSpaceScale(spacedText, wordSpaces, scale);
                                measure.setLetterSpacing(1f);
                                float perUnit = drawnWidth(spacedText, measure, width) - expanded;
                                if (perUnit > 0f) {
                                    letterSpacing = Math.min(MAX_POSITIVE_LETTER_SPACING,
                                            remaining / perUnit);
                                }
                            }
                        }
                    } else if (slack < 0f) {
                        if (perSpace > 0f) {
                            float wantedScale = 1f + slack / perSpace;
                            if (wantedScale >= MIN_WORD_SPACE_SCALE) {
                                scale = wantedScale;
                            } else {
                                scale = MIN_WORD_SPACE_SCALE;
                                setWordSpaceScale(spacedText, wordSpaces, scale);
                                float atFloor = natural + perSpace * (scale - 1f);
                                if (atFloor > target) {
                                    measure.setLetterSpacing(MAX_NEGATIVE_LETTER_SPACING);
                                    float atFloorWithTracking = drawnWidth(
                                            spacedText, measure, width);
                                    if (atFloorWithTracking <= target
                                            && atFloor > atFloorWithTracking) {
                                        float fraction = (target - atFloor)
                                                / (atFloorWithTracking - atFloor);
                                        letterSpacing = MAX_NEGATIVE_LETTER_SPACING
                                                * Math.max(0f, Math.min(1f, fraction));
                                    } else if (atFloorWithTracking > target) {
                                        setWordSpaceScale(spacedText, wordSpaces, 0f);
                                        float atZeroWithTracking = drawnWidth(
                                                spacedText, measure, width);
                                        if (atZeroWithTracking <= target
                                                && atFloorWithTracking > atZeroWithTracking) {
                                            float fraction = (target - atZeroWithTracking)
                                                    / (atFloorWithTracking - atZeroWithTracking);
                                            scale = MIN_WORD_SPACE_SCALE
                                                    * Math.max(0f, Math.min(1f, fraction));
                                        } else {
                                            scale = 0f;
                                        }
                                        letterSpacing = MAX_NEGATIVE_LETTER_SPACING;
                                    }
                                }
                            }
                        } else {
                            measure.setLetterSpacing(MAX_NEGATIVE_LETTER_SPACING);
                            float atLimit = drawnWidth(spacedText, measure, width);
                            if (atLimit <= target && natural > atLimit) {
                                float fraction = (target - natural) / (atLimit - natural);
                                letterSpacing = MAX_NEGATIVE_LETTER_SPACING
                                        * Math.max(0f, Math.min(1f, fraction));
                            } else {
                                letterSpacing = MAX_NEGATIVE_LETTER_SPACING;
                            }
                        }
                    }

                    ScaleXSpan[] wordSpans = makeWordSpaceSpans(wordSpaces.length, scale);
                    applyWordSpaceSpans(spacedText, wordSpaces, wordSpans);
                    measure.setLetterSpacing(0f);
                    row.setLetterSpacing(letterSpacing);
                    letterSpacings[i] = letterSpacing;
                    wordSpaceSpans[i] = wordSpans;
                }
                PageTypographyResult result = new PageTypographyResult(childCount, sizePx,
                        letterSpacings, spacesByChild, wordSpaceSpans);
                cache.put(key, result);
                return true;
            }

            private static void applyCachedTypography(LinearLayout lines,
                                                     PageTypographyResult result) {
                float strokePx = result.sizePx * EMBOLDEN;
                for (int i = 0; i < result.childCount; i++) {
                    View child = lines.getChildAt(i);
                    TextView row = textRow(child);
                    if (row == null) {
                        if (child instanceof TextView) {
                            TextView other = (TextView) child;
                            if (BASMALA.contentEquals(other.getText())) {
                                float small = result.sizePx * 0.85f;
                                other.setTextSize(TypedValue.COMPLEX_UNIT_PX, small);
                                thicken(other, small * EMBOLDEN);
                            }
                        }
                        continue;
                    }
                    if (row.getText().length() == 0) {
                        continue;
                    }
                    row.setTextSize(TypedValue.COMPLEX_UNIT_PX, result.sizePx);
                    thicken(row, strokePx);
                    Spannable text = (Spannable) row.getText();
                    int[] spaces = result.wordSpaceStarts[i];
                    ScaleXSpan[] spans = result.wordSpaceSpans[i];
                    applyWordSpaceSpans(text, spaces == null ? new int[0] : spaces,
                            spans == null ? new ScaleXSpan[0] : spans);
                    row.setLetterSpacing(result.letterSpacings[i]);
                }
            }

            /** Copy the styled row into mutable text and remove any stale word-space scales. */
            private static Spannable prepareWordSpaceSpans(TextView row) {
                SpannableString copy = new SpannableString(row.getText());
                ScaleXSpan[] previous = copy.getSpans(0, copy.length(), ScaleXSpan.class);
                for (ScaleXSpan span : previous) {
                    copy.removeSpan(span);
                }
                row.setText(copy, TextView.BufferType.SPANNABLE);
                return (Spannable) row.getText();
            }

            /** Positions of ordinary inter-word spaces; medallion thin spaces are excluded. */
            private static int[] wordSpaceStarts(CharSequence text) {
                int count = 0;
                for (int i = 0; i < text.length(); i++) {
                    if (text.charAt(i) == ' ') {
                        count++;
                    }
                }
                int[] starts = new int[count];
                int at = 0;
                for (int i = 0; i < text.length(); i++) {
                    if (text.charAt(i) == ' ') {
                        starts[at++] = i;
                    }
                }
                return starts;
            }

            private static ScaleXSpan[] makeWordSpaceSpans(int count, float scale) {
                if (count == 0 || Math.abs(scale - 1f) < 0.0001f) {
                    return new ScaleXSpan[0];
                }
                ScaleXSpan[] spans = new ScaleXSpan[count];
                for (int i = 0; i < count; i++) {
                    spans[i] = new ScaleXSpan(scale);
                }
                return spans;
            }

            private static void applyWordSpaceSpans(Spannable text, int[] starts,
                                                    ScaleXSpan[] spans) {
                ScaleXSpan[] previous = text.getSpans(0, text.length(), ScaleXSpan.class);
                for (ScaleXSpan span : previous) {
                    text.removeSpan(span);
                }
                int count = Math.min(starts.length, spans.length);
                for (int i = 0; i < count; i++) {
                    int start = starts[i];
                    if (start >= 0 && start + 1 <= text.length()) {
                        text.setSpan(spans[i], start, start + 1,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
            }

            /** Scale only ordinary spaces, preserving every glyph and existing style span. */
            private static void setWordSpaceScale(Spannable text, int[] starts, float scale) {
                ScaleXSpan[] previous = text.getSpans(0, text.length(), ScaleXSpan.class);
                for (ScaleXSpan span : previous) {
                    text.removeSpan(span);
                }
                if (Math.abs(scale - 1f) < 0.0001f) {
                    return;
                }
                for (int start : starts) {
                    text.setSpan(new ScaleXSpan(scale), start, start + 1,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }

            /** Thickens a row without drawing a stroke around each glyph. */
            private static void thicken(TextView row, float ignoredStrokePx) {
                TextPaint paint = row.getPaint();
                paint.setStyle(Paint.Style.FILL);
                paint.setStrokeWidth(0f);
                paint.setFakeBoldText(true);
            }

            static Line copyLineForDisplay(Line source, int playingSura, int playingAyah,
                                           int playingColor, Tasmee3 tasmee3, int maskColor) {
                Line display = new Line();
                display.text = new SpannableString(source.text);
                display.ranges = source.ranges;
                display.words = source.words;
                display.terminal = source.terminal;
                if (playingSura != 0 && display.ranges != null) {
                    for (int[] range : display.ranges) {
                        if (range[2] == playingSura && range[3] == playingAyah) {
                            int from = Math.max(0, range[0]);
                            int to = Math.min(range[1] + 1, display.text.length());
                            if (to > from) {
                                ((Spannable) display.text).setSpan(
                                        new android.text.style.BackgroundColorSpan(playingColor),
                                        from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            }
                            break;
                        }
                    }
                }
                if (tasmee3 != null && tasmee3.on) {
                    maskHiddenWords(display, tasmee3, maskColor);
                }
                return display;
            }

            /**
             * Draws the hidden words of a line as one continuous rule, the way a printed
             * mushaf rules out a line to be recited from memory: consecutive hidden words of
             * the same ayah share a single span, so the space between them is ruled too. The
             * rule stops at the ayah's medallion, which keeps its own span, and a revealed
             * word breaks it. The span keeps the advance of the words it covers, so the line
             * does not reflow.
             */
            static int maskHiddenWords(Line line, Tasmee3 tasmee3, int color) {
                if (line == null || tasmee3 == null || line.words == null
                        || !(line.text instanceof Spannable)) {
                    return 0;
                }
                Spannable spannable = (Spannable) line.text;
                int length = spannable.length();
                int masked = 0;
                int runStart = -1;
                int runEnd = -1;
                int runSura = 0;
                int runAyah = 0;
                for (int[] word : line.words) {
                    if (word == null || word.length < 5) {
                        continue;
                    }
                    if (!tasmee3.hidden(word[2], word[3], word[4])) {
                        if (runStart >= 0) {
                            applyMask(spannable, runStart, runEnd, color, length);
                            runStart = -1;
                        }
                        continue;
                    }
                    masked++;
                    if (runStart >= 0 && runSura == word[2] && runAyah == word[3]) {
                        runEnd = word[1] + 1;
                    } else {
                        if (runStart >= 0) {
                            applyMask(spannable, runStart, runEnd, color, length);
                        }
                        runStart = word[0];
                        runEnd = word[1] + 1;
                        runSura = word[2];
                        runAyah = word[3];
                    }
                }
                if (runStart >= 0) {
                    applyMask(spannable, runStart, runEnd, color, length);
                }
                return masked;
            }

            private static void applyMask(Spannable spannable, int start, int end, int color,
                                          int length) {
                int from = Math.max(0, Math.min(start, length));
                int to = Math.max(from, Math.min(end, length));
                if (to <= from) {
                    return;
                }
                spannable.setSpan(new MaskSpan(color), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }

            /** The text lines carry their ayah ranges; headers and the basmala do not. */
            private static TextView textRow(View child) {
                if (!(child instanceof TextView) || !(child.getTag() instanceof Line)) {
                    return null;
                }
                return (TextView) child;
            }

            /**
             * Width of a line as it is actually drawn, measured through a real layout so
             * the ayah medallions and the letter spacing are both included.
             */
            private static float drawnWidth(CharSequence text, TextPaint paint, int width) {
                if (text == null || text.length() == 0) {
                    return 0f;
                }
                int bound = Math.max(width * 4, 2000);
                StaticLayout layout = StaticLayout.Builder
                        .obtain(text, 0, text.length(), paint, bound)
                        .setIncludePad(false)
                        .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                        .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                        .build();
                float widest = 0f;
                for (int i = 0; i < layout.getLineCount(); i++) {
                    widest = Math.max(widest, layout.getLineWidth(i));
                }
                return widest;
            }

            /**
             * Maps every rendered word of the line to its ayah and to its 1-based position
             * in that ayah, counted over the whitespace-separated words of the stored ayah
             * text. The count comes from the ayah, not from the line, so an ayah that runs
             * over several lines or pages keeps one continuous numbering: the first word of
             * the next line is found by matching the line's words against the ayah's words
             * at or after the position the previous line stopped at.
             */
            static int[][] buildWordSpans(String text, JSONArray segments, int[] ends, int placed,
                                          DbHelper db, Map<String, String[]> cache) {
                if (segments == null || db == null || cache == null) {
                    return new int[0][];
                }
                List<int[]> spans = new ArrayList<>();
                Map<Integer, Integer> cursor = new HashMap<>();
                for (int i = 0; i < segments.length(); i++) {
                    JSONArray segment = segments.optJSONArray(i);
                    if (segment == null || segment.length() < 4) {
                        continue;
                    }
                    int sura = segment.optInt(2);
                    int ayah = segment.optInt(3);
                    int from = Math.max(0, Math.min(segment.optInt(0), text.length()));
                    int to = Math.max(from, Math.min(segment.optInt(1), text.length() - 1));
                    if (to < from) {
                        continue;
                    }
                    String[] ayahWords = ayahWords(db, cache, sura, ayah);
                    if (ayahWords.length == 0) {
                        continue;
                    }
                    List<int[]> tokens = tokens(text, from, to);
                    if (tokens.isEmpty()) {
                        continue;
                    }
                    String[] portion = new String[tokens.size()];
                    for (int k = 0; k < tokens.size(); k++) {
                        int[] token = tokens.get(k);
                        portion[k] = text.substring(token[0], token[1]);
                    }
                    int key = sura * 1000 + ayah;
                    Integer seen = cursor.get(key);
                    int found = align(ayahWords, portion, seen == null ? 0 : seen);
                    if (found < 0) {
                        found = align(ayahWords, portion, 0);
                    }
                    if (found < 0) {
                        // the line's text and the ayah's text disagree here; no gloss is
                        // better than a gloss on the wrong word
                        continue;
                    }
                    for (int k = 0; k < tokens.size(); k++) {
                        int[] token = tokens.get(k);
                        int start = token[0] + shiftFor(token[0], ends, placed);
                        int end = (token[1] - 1) + shiftFor(token[1] - 1, ends, placed);
                        if (end < start) {
                            continue;
                        }
                        spans.add(new int[]{start, end, sura, ayah, found + k + 1});
                    }
                    cursor.put(key, found + portion.length);
                }
                return spans.toArray(new int[0][]);
            }

            /** Whitespace-separated tokens of text[from..to], as {start, endExclusive}. */
            private static List<int[]> tokens(String text, int from, int to) {
                List<int[]> out = new ArrayList<>();
                int i = from;
                while (i <= to) {
                    while (i <= to && Character.isWhitespace(text.charAt(i))) {
                        i++;
                    }
                    int start = i;
                    while (i <= to && !Character.isWhitespace(text.charAt(i))) {
                        i++;
                    }
                    if (i > start) {
                        out.add(new int[]{start, i});
                    }
                }
                return out;
            }

            /** First index at or after `from` where the portion sits in the ayah, or -1. */
            private static int align(String[] ayahWords, String[] portion, int from) {
                for (int start = Math.max(0, from);
                     start + portion.length <= ayahWords.length; start++) {
                    boolean same = true;
                    for (int k = 0; k < portion.length; k++) {
                        if (!ayahWords[start + k].equals(portion[k])) {
                            same = false;
                            break;
                        }
                    }
                    if (same) {
                        return start;
                    }
                }
                return -1;
            }

            private static String[] ayahWords(DbHelper db, Map<String, String[]> cache,
                                              int sura, int ayah) {
                String key = sura + ":" + ayah;
                String[] cached = cache.get(key);
                if (cached != null) {
                    return cached;
                }
                String text = db.ayahText(sura, ayah);
                String[] words = new String[0];
                if (text != null) {
                    String trimmed = text.trim();
                    if (!trimmed.isEmpty()) {
                        words = trimmed.split("\\s+");
                    }
                }
                if (cache.size() > 4000) {
                    cache.clear();
                }
                cache.put(key, words);
                return words;
            }

            /** The coloured line plus the ayah ranges in the rendered string. */
            static class Line {
                CharSequence text;
                int[][] ranges;
                /** {start, end, sura, ayah, wordIndex} per rendered word, in reading order. */
                int[][] words;
                boolean terminal;
            }

            /**
             * Colours the line, drops an ayah medallion where each ayah ends, and
             * reports the ayah ranges in rendered coordinates so a tap can be
             * resolved to the ayah under the finger.
             */
            static Line buildLine(String text, String packed, JSONArray segments, JSONArray badges,
                                  Map<Integer, Integer> colors, int badgeColor, float sizePx,
                                  DbHelper db, Map<String, String[]> wordCache,
                                  Map<Integer, Set<Integer>> bookmarkedBySura, int ribbonColor) {
                Line out = new Line();
                int count = segments == null ? 0 : segments.length();

                // Insertion points in source order: a medallion where an ayah ends, a ribbon
                // where a bookmarked ayah starts. Each one is a thin space carrying a span,
                // so the line's own text is untouched and nothing is replaced.
                // The ribbon hangs on the ayah's own medallion, which is the one place an
                // ayah occupies exactly once however many lines it runs over: the medallion
                // is inserted where the ayah ends, and an ayah ends on one line only. A
                // bookmark is looked up per badge, so a multi-line ayah cannot produce a
                // ribbon per line, and the position is the ayah's end offset rather than the
                // start of whatever line it happens to be on.
                List<int[]> inserts = new ArrayList<>();
                int badgeCount = badges == null ? 0 : badges.length();
                for (int i = 0; i < badgeCount; i++) {
                    JSONArray badge = badges.optJSONArray(i);
                    if (badge == null) {
                        continue;
                    }
                    int end = badge.optInt(2);
                    if (end < 0 || end > text.length()) {
                        continue;
                    }
                    int badgeAyah = badge.optInt(1);
                    int badgeSura = suraOfAyah(segments, badgeAyah);
                    boolean marked = false;
                    if (badgeSura > 0 && db != null && bookmarkedBySura != null) {
                        Set<Integer> marks = bookmarkedBySura.get(badgeSura);
                        if (marks == null) {
                            marks = db.bookmarkedAyahs(badgeSura);
                            bookmarkedBySura.put(badgeSura, marks);
                        }
                        marked = marks.contains(badgeAyah);
                    }
                    if (marked) {
                        // inserted first, so in an RTL line it sits to the right of the
                        // medallion, between the ayah's last letter and the medallion
                        inserts.add(new int[]{end, 0, badgeSura * 1000 + badgeAyah});
                    }
                    inserts.add(new int[]{end, 1, badgeAyah});
                }
                java.util.Collections.sort(inserts, (a, b) -> a[0] != b[0] ? a[0] - b[0] : a[1] - b[1]);

                StringBuilder builder = new StringBuilder(text.length() + inserts.size());
                int[] insertAt = new int[inserts.size()];
                int[] at = new int[inserts.size()];
                int[] kind = new int[inserts.size()];
                int[] numbers = new int[inserts.size()];
                int placed = 0;
                int previous = 0;
                for (int i = 0; i < inserts.size(); i++) {
                    int[] insert = inserts.get(i);
                    int offset = Math.max(previous, Math.min(insert[0], text.length()));
                    builder.append(text, previous, offset);
                    at[placed] = builder.length();
                    insertAt[placed] = offset;
                    kind[placed] = insert[1];
                    numbers[placed] = insert[2];
                    builder.append('\u2009');
                    previous = offset;
                    placed++;
                }
                builder.append(text, previous, text.length());

                SpannableString spannable = new SpannableString(builder.toString());
                if (!packed.isEmpty() && !colors.isEmpty()) {
                    for (String segment : packed.split(";")) {
                        String[] fields = segment.split(",");
                        if (fields.length != 3) {
                            continue;
                        }
                        int start;
                        int end;
                        int classId;
                        try {
                            start = Integer.parseInt(fields[0]);
                            end = Integer.parseInt(fields[1]);
                            classId = Integer.parseInt(fields[2]);
                        } catch (NumberFormatException bad) {
                            continue;
                        }
                        Integer color = colors.get(classId);
                        if (color == null) {
                            continue;
                        }
                        int safeStart = Tajweed.snapStart(text, start);
                        int safeEnd = Tajweed.snapEnd(text, end);
                        int from = safeStart + shiftFor(safeStart, insertAt, placed);
                        int to = safeEnd + shiftFor(safeEnd, insertAt, placed);
                        if (to > from && to <= spannable.length()) {
                            spannable.setSpan(new ForegroundColorSpan(color), from, to,
                                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        }
                    }
                }
                List<int[]> ribbonAt = new ArrayList<>();
                for (int i = 0; i < placed; i++) {
                    if (kind[i] == 1) {
                        spannable.setSpan(new AyahMedallionSpan(MainActivity.arabic(numbers[i]), badgeColor),
                                at[i], at[i] + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    } else {
                        ribbonAt.add(new int[]{at[i], numbers[i]});
                    }
                }

                int[][] ranges = new int[count][];
                int filled = 0;
                for (int i = 0; i < count; i++) {
                    JSONArray segment = segments.optJSONArray(i);
                    if (segment == null || segment.length() < 4) {
                        continue;
                    }
                    int from = segment.optInt(0) + shiftFor(segment.optInt(0), insertAt, placed);
                    int to = segment.optInt(1) + shiftFor(segment.optInt(1), insertAt, placed) - 1;
                    if (to < from) {
                        continue;
                    }
                    int rangeSura = segment.optInt(2);
                    int rangeAyah = segment.optInt(3);
                    ranges[filled++] = new int[]{from, to, rangeSura, rangeAyah};
                }
                out.ranges = new int[filled][];
                System.arraycopy(ranges, 0, out.ranges, 0, filled);
                // the two marks that were not appearing are the last two spans applied, to
                // this one object, which is the object that is set on the row
                for (int[] ribbon : ribbonAt) {
                    spannable.setSpan(new BookmarkRibbonSpan(ribbonColor), ribbon[0], ribbon[0] + 1,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                out.text = spannable;
                out.words = buildWordSpans(text, segments, insertAt, placed, db, wordCache);
                return out;
            }

            /** The sura of an ayah number carried by this line, or -1 if the line has none. */
            private static int suraOfAyah(JSONArray segments, int ayah) {
                if (segments == null) {
                    return -1;
                }
                int found = -1;
                for (int i = 0; i < segments.length(); i++) {
                    JSONArray segment = segments.optJSONArray(i);
                    if (segment == null || segment.length() < 4) {
                        continue;
                    }
                    if (segment.optInt(3) == ayah) {
                        found = segment.optInt(2);
                    }
                }
                return found;
            }

            private static int shiftFor(int offset, int[] ends, int count) {
                int shift = 0;
                for (int i = 0; i < count; i++) {
                    if (ends[i] >= 0 && ends[i] <= offset) {
                        shift++;
                    }
                }
                return shift;
            }

            /**
             * A tap resolves to the ayah under the finger. The listener consumes
             * ACTION_DOWN so the TextView keeps the gesture (a view that returns
             * false on DOWN never sees the UP); a drag is taken away by the pager
             * before it can be mistaken for a tap.
             */
            private static void attachTap(TextView row, final int[][] ranges, final PageActions actions) {
                if (ranges == null || ranges.length == 0) {
                    return;
                }
                row.setOnTouchListener((view, event) -> {
                    if (event.getAction() == MotionEvent.ACTION_DOWN) {
                        return true;
                    }
                    if (event.getAction() != MotionEvent.ACTION_UP) {
                        return true;
                    }
                    Layout layout = ((TextView) view).getLayout();
                    if (layout == null) {
                        return true;
                    }
                    int offset = layout.getOffsetForHorizontal(0, event.getX());
                    for (int[] range : ranges) {
                        if (offset >= range[0] && offset <= range[1]) {
                            actions.onAyahTapped(range[2], range[3]);
                            return true;
                        }
                    }
                    return true;
                });
            }
        }
    }

    /** The ayah number, drawn as a small ring at the end of the ayah. */
    /**
     * The red ribbon on a bookmarked ayah. It is a ReplacementSpan like the medallion, and
     * it draws with the same kind of canvas calls the medallion uses, so nothing in the path
     * can be null, unscaled or cached: the medallion renders on these rows, so this does.
     *
     * It takes a hundredth of the text size of width, just enough to be a real run in the
     * line and far too little to move the justified text.
     */
    static class BookmarkRibbonSpan extends ReplacementSpan {

        private final int color;

        BookmarkRibbonSpan(int color) {
            this.color = color;
        }

        @Override
        public int getSize(@NonNull Paint paint, CharSequence text, int start, int end,
                           Paint.FontMetricsInt metrics) {
            // the same width the ribbon paints, so it paints inside its own advance the way
            // the medallion does: the one span shape that provably renders on these rows
            return Math.max(2, Math.round(paint.getTextSize() * 0.20f));
        }

        @Override
        public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int y, int bottom, @NonNull Paint paint) {
            float size = paint.getTextSize();
            float width = Math.max(2f, size * 0.20f);
            float height = Math.max(3f, size * 0.52f);
            // x is where the ayah's first character starts, which in an RTL line is that
            // word's right edge: the ribbon hangs from the top of the line there and drops
            // over the top-right corner of the first word
            float right = x;
            float left = right - width;
            float ribbonTop = top;
            float ribbonBottom = top + height;
            Path path = new Path();
            path.moveTo(left, ribbonTop);
            path.lineTo(right, ribbonTop);
            path.lineTo(right, ribbonBottom);
            path.lineTo((left + right) / 2f, ribbonBottom - height * 0.30f);
            path.lineTo(left, ribbonBottom);
            path.close();
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(color);
            canvas.drawPath(path, fill);
        }
    }

    /**
     * The memorisation mode. Only the surah it was started on is masked, and a word is
     * hidden until the reveal cursor has passed it: revealed counts how many words of that
     * ayah are already shown, so revealing one word is a single increment.
     */
    static class Tasmee3 {
        boolean on;
        int sura;
        int ayah;
        final Map<Integer, Integer> revealed = new HashMap<>();

        void clear() {
            revealed.clear();
        }

        int shown(int sura, int ayah) {
            Integer count = revealed.get(sura * 1000 + ayah);
            return count == null ? 0 : count;
        }

        void show(int sura, int ayah, int words) {
            revealed.put(sura * 1000 + ayah, words);
        }

        /** wordIndex is 1-based, as buildWordSpans numbers the words of an ayah. */
        boolean hidden(int sura, int ayah, int wordIndex) {
            return on && sura == this.sura && wordIndex > shown(sura, ayah);
        }
    }

    /**
     * One hidden word. It keeps the word's own advance, so the line does not reflow when a
     * word is revealed, and draws a thin dash across that advance instead of the letters.
     */
    static class MaskSpan extends ReplacementSpan {

        private final int color;

        MaskSpan(int color) {
            this.color = color;
        }

        @Override
        public int getSize(@NonNull Paint paint, CharSequence text, int start, int end,
                           Paint.FontMetricsInt metrics) {
            return Math.round(paint.measureText(text, start, end));
        }

        @Override
        public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int y, int bottom, @NonNull Paint paint) {
            float width = paint.measureText(text, start, end);
            Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
            dash.setColor(color);
            dash.setStrokeWidth(Math.max(1.5f, paint.getTextSize() * 0.05f));
            dash.setStrokeCap(Paint.Cap.ROUND);
            float middle = (top + bottom) / 2f;
            canvas.drawLine(x, middle, x + width, middle, dash);
        }
    }

    static class AyahMedallionSpan extends ReplacementSpan {

        /** The medallion is 1.35 times the text size, read from the paint in use. */
        static final float SCALE = 1.35f;

        private final String label;
        private final int color;

        AyahMedallionSpan(String label, int color) {
            this.label = label;
            this.color = color;
        }

        @Override
        public int getSize(@NonNull Paint paint, CharSequence text, int start, int end,
                           Paint.FontMetricsInt metrics) {
            return Math.round(paint.getTextSize() * SCALE);
        }

        @Override
        public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end,
                         float x, int top, int y, int bottom, @NonNull Paint paint) {
            float diameter = paint.getTextSize() * SCALE;
            float radius = diameter / 2f;
            float cx = x + radius;
            float cy = (top + bottom) / 2f;

            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(Math.max(1.5f, diameter * 0.045f));
            ring.setColor(color);
            canvas.drawCircle(cx, cy, radius - ring.getStrokeWidth(), ring);

            // eight petals around the ring: the floral medallion of the printed page
            Paint petal = new Paint(Paint.ANTI_ALIAS_FLAG);
            petal.setStyle(Paint.Style.STROKE);
            petal.setStrokeWidth(Math.max(1.2f, diameter * 0.035f));
            petal.setColor(color);
            float petalRadius = diameter * 0.115f;
            float orbit = radius - petalRadius - ring.getStrokeWidth() * 0.4f;
            for (int i = 0; i < 8; i++) {
                double angle = Math.PI / 4 * i + Math.PI / 8;
                canvas.drawCircle(cx + (float) (Math.cos(angle) * orbit),
                        cy + (float) (Math.sin(angle) * orbit), petalRadius, petal);
            }

            canvas.drawCircle(cx, cy, radius * 0.62f, ring);

            Paint digits = new Paint(Paint.ANTI_ALIAS_FLAG);
            digits.setColor(color);
            digits.setTextSize(diameter * 0.42f);
            digits.setTextAlign(Paint.Align.CENTER);
            digits.setTypeface(paint.getTypeface());
            canvas.drawText(label, cx, cy + diameter * 0.15f, digits);
        }
    }

    static class PageData {
        int page;
        int juz;
        int firstSura;
        int lastSura;
        String suraName;
        String slotsJson;
    }

    static class ReadingState {
        int sura = 1;
        int ayah = 1;
    }

    static class Bookmark {
        int sura;
        int ayah;
        String suraName;
    }

    static class Row {
        String number;
        String title;
        String meta;
        String side;
        String readKind;
        String readCollectionId;
        String readItemId;
        Runnable action;
        boolean nextBookButton;
    }

    // ------------------------------------------------------------ tajweed

    static class Tajweed {

        /**
         * A mark must keep its base letter: a colour span that starts or ends
         * between them makes Android draw the mark on its own, beside the letter.
         * So every boundary is pushed out to the edge of the cluster it falls in.
         */
        static int snapStart(String text, int index) {
            while (index > 0 && index < text.length() && isMark(text.charAt(index))) {
                index--;
            }
            return index;
        }

        static int snapEnd(String text, int index) {
            while (index < text.length() && isMark(text.charAt(index))) {
                index++;
            }
            return index;
        }

        static boolean isMark(char c) {
            int type = Character.getType(c);
            return type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK;
        }

        static CharSequence colorize(String text, String packed, Map<Integer, Integer> colors) {
            SpannableString spannable = new SpannableString(text);
            if (packed == null || packed.isEmpty() || colors.isEmpty()) {
                return spannable;
            }
            int[] indexMap = codePointIndexMap(text);
            String[] segments = packed.split(";");
            for (String segment : segments) {
                if (segment.isEmpty()) {
                    continue;
                }
                String[] fields = segment.split(",");
                if (fields.length != 3) {
                    continue;
                }
                int start;
                int end;
                int classId;
                try {
                    start = Integer.parseInt(fields[0]);
                    end = Integer.parseInt(fields[1]);
                    classId = Integer.parseInt(fields[2]);
                } catch (NumberFormatException e) {
                    continue;
                }
                Integer color = colors.get(classId);
                if (color == null || start < 0 || end >= indexMap.length) {
                    continue;
                }
                int from = indexMap[snapStart(text, start)];
                int to = indexMap[snapEnd(text, end)];
                if (to > from) {
                    spannable.setSpan(new ForegroundColorSpan(color), from, to,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            return spannable;
        }

        /** Code point index -> UTF-16 index. The offsets in the seed count code points. */
        static int[] codePointIndexMap(String text) {
            int count = text.codePointCount(0, text.length());
            int[] map = new int[count + 1];
            int codePoint = 0;
            int index = 0;
            while (index < text.length()) {
                map[codePoint] = index;
                index += Character.charCount(text.codePointAt(index));
                codePoint++;
            }
            map[count] = text.length();
            return map;
        }
    }

    // ------------------------------------------------------------ database

    static class DbHelper extends SQLiteOpenHelper {

        private final Context context;
        private boolean seeding;

        DbHelper(Context context) {
            super(context, "quran.db", null, 6);
            this.context = context;
            // the installed tables come first: the seed step below writes a row into one
            ensureTafsirInstalled();
            ensureHadithInstalled();
            ensureSharhInstalled();
            // heal whatever a previous launch could not seed, before the UI reads anything
            ensureSeeded();
        }

        @Override
        public void onCreate(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE sura (id INTEGER PRIMARY KEY, name_ar TEXT NOT NULL,"
                    + " name_en TEXT NOT NULL, ayah_count INTEGER NOT NULL, revelation TEXT NOT NULL,"
                    + " has_basmalah INTEGER NOT NULL, first_ayah_id INTEGER NOT NULL)");
            database.execSQL("CREATE TABLE ayah (id INTEGER PRIMARY KEY, sura INTEGER NOT NULL,"
                    + " ayah INTEGER NOT NULL, juz INTEGER NOT NULL, hizb INTEGER NOT NULL,"
                    + " rub INTEGER NOT NULL, page INTEGER NOT NULL, sajda INTEGER NOT NULL,"
                    + " tajweed TEXT NOT NULL, text TEXT NOT NULL)");
            database.execSQL("CREATE UNIQUE INDEX index_ayah_sura_ayah ON ayah(sura, ayah)");
            database.execSQL("CREATE INDEX index_ayah_page ON ayah(page)");
            database.execSQL("CREATE TABLE tajweed_class (id INTEGER PRIMARY KEY, name_ar TEXT NOT NULL,"
                    + " name_en TEXT NOT NULL, color TEXT NOT NULL, priority INTEGER NOT NULL)");
            database.execSQL("CREATE TABLE tafsir_source (id TEXT PRIMARY KEY, name_ar TEXT NOT NULL,"
                    + " name_en TEXT NOT NULL, author_ar TEXT NOT NULL, sort_order INTEGER NOT NULL)");
            database.execSQL("CREATE TABLE IF NOT EXISTS hadith_installed (id TEXT PRIMARY KEY,"
                    + " name_ar TEXT NOT NULL, bytes INTEGER NOT NULL,"
                    + " installed_at INTEGER NOT NULL)");
            database.execSQL("CREATE TABLE IF NOT EXISTS sharh_installed (id TEXT PRIMARY KEY,"
                    + " title_ar TEXT NOT NULL, author_ar TEXT NOT NULL, bytes INTEGER NOT NULL,"
                    + " installed_at INTEGER NOT NULL)");
            database.execSQL("CREATE TABLE IF NOT EXISTS tafsir_installed (id TEXT PRIMARY KEY,"
                    + " name_ar TEXT NOT NULL, author_ar TEXT NOT NULL, bytes INTEGER NOT NULL,"
                    + " installed_at INTEGER NOT NULL)");
            database.execSQL("CREATE TABLE bookmark (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + " sura INTEGER NOT NULL, ayah INTEGER NOT NULL, kind INTEGER NOT NULL DEFAULT 0,"
                    + " created_at INTEGER NOT NULL)");
            database.execSQL("CREATE UNIQUE INDEX index_bookmark_sura_ayah ON bookmark(sura, ayah, kind)");
            database.execSQL("CREATE TABLE reading_state (id INTEGER PRIMARY KEY, sura INTEGER NOT NULL,"
                    + " ayah INTEGER NOT NULL, page INTEGER NOT NULL DEFAULT 1, updated_at INTEGER NOT NULL)");
            database.execSQL("CREATE TABLE read_item (kind TEXT NOT NULL, collection_id TEXT NOT NULL,"
                    + " item_id TEXT NOT NULL, PRIMARY KEY(kind, collection_id, item_id))");
            database.execSQL("CREATE TABLE page (id INTEGER PRIMARY KEY, juz INTEGER NOT NULL,"
                    + " first_sura INTEGER NOT NULL, last_sura INTEGER NOT NULL,"
                    + " first_ayah INTEGER NOT NULL, slots TEXT NOT NULL)");
            ensureSeeded(database);
        }

        @Override
        public void onUpgrade(SQLiteDatabase database, int oldVersion, int newVersion) {
            database.execSQL("CREATE TABLE IF NOT EXISTS seed_step (name TEXT PRIMARY KEY,"
                    + " done_at INTEGER NOT NULL)");
            if (oldVersion < 2) {
                database.execSQL("ALTER TABLE bookmark ADD COLUMN kind INTEGER NOT NULL DEFAULT 0");
                database.execSQL("ALTER TABLE reading_state ADD COLUMN page INTEGER NOT NULL DEFAULT 1");
                database.execSQL("CREATE TABLE IF NOT EXISTS page (id INTEGER PRIMARY KEY, juz INTEGER NOT NULL,"
                        + " first_sura INTEGER NOT NULL, last_sura INTEGER NOT NULL,"
                        + " first_ayah INTEGER NOT NULL, slots TEXT NOT NULL)");
                runStep(database, "pages", () -> seedPages(database));
            }
            if (oldVersion < 5) {
                markExistingSeeds(database);
                ensureSeeded(database);
            }
            if (oldVersion < 6) {
                database.execSQL("CREATE TABLE IF NOT EXISTS read_item (kind TEXT NOT NULL,"
                        + " collection_id TEXT NOT NULL, item_id TEXT NOT NULL,"
                        + " PRIMARY KEY(kind, collection_id, item_id))");
            }
        }

        /** Persistent read checkmarks, scoped by story id or book id plus hadith number. */
        boolean isReadItemMarked(String kind, String collectionId, String itemId) {
            if (kind == null || collectionId == null || itemId == null || itemId.isEmpty()) {
                return false;
            }
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT 1 FROM read_item WHERE kind = ? AND collection_id = ? AND item_id = ? LIMIT 1",
                    new String[]{kind, collectionId, itemId})) {
                return cursor.moveToFirst();
            }
        }

        void setReadItemMarked(String kind, String collectionId, String itemId, boolean marked) {
            if (kind == null || collectionId == null || itemId == null || itemId.isEmpty()) {
                return;
            }
            SQLiteDatabase database = getWritableDatabase();
            String[] key = {kind, collectionId, itemId};
            if (!marked) {
                database.delete("read_item", "kind = ? AND collection_id = ? AND item_id = ?", key);
                return;
            }
            ContentValues values = new ContentValues();
            values.put("kind", kind);
            values.put("collection_id", collectionId);
            values.put("item_id", itemId);
            database.insertWithOnConflict("read_item", null, values, SQLiteDatabase.CONFLICT_REPLACE);
        }

        /** أسباب النزول: one row per report, several books may report the same ayah. */
        private void createAsbab(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE IF NOT EXISTS asbab (surah INTEGER NOT NULL,"
                    + " ayah INTEGER NOT NULL, book_id INTEGER NOT NULL, book_name TEXT NOT NULL,"
                    + " text TEXT NOT NULL)");
            database.execSQL("CREATE INDEX IF NOT EXISTS index_asbab_surah_ayah ON asbab(surah, ayah)");
        }

        /** Word glosses: one row covers a span of words inside one ayah. */
        private void createWordMeaning(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE IF NOT EXISTS word_meaning (surah INTEGER NOT NULL,"
                    + " ayah INTEGER NOT NULL, word_from INTEGER NOT NULL, word_to INTEGER NOT NULL,"
                    + " meaning TEXT NOT NULL, book_id INTEGER NOT NULL, book_name TEXT NOT NULL)");
            database.execSQL("CREATE INDEX IF NOT EXISTS index_word_meaning_ayah"
                    + " ON word_meaning(surah, ayah)");
        }

        /**
         * Loads seed/word_meaning.jsonl.gz when the build carries it. Without the asset the
         * table stays empty and a long press simply shows nothing.
         */
        private boolean seedWordMeaning(SQLiteDatabase database) {
            if (!assetExists("seed/word_meaning.jsonl.gz")) {
                Log.w(TAG, "no seed/word_meaning.jsonl.gz in this build");
                return false;
            }
            int rows = 0;
            // a retry after a failed read starts from a clean table, so a step that runs
            // twice cannot duplicate rows
            database.delete("word_meaning", null, null);
            database.beginTransaction();
            try {
                try (BufferedReader reader = openGzip("seed/word_meaning.jsonl.gz")) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty()) {
                            continue;
                        }
                        try {
                            JSONObject row = new JSONObject(line);
                            ContentValues values = new ContentValues();
                            values.put("surah", row.getInt("surah"));
                            values.put("ayah", row.getInt("ayah"));
                            values.put("word_from", row.getInt("word_from"));
                            values.put("word_to", row.getInt("word_to"));
                            values.put("meaning", row.getString("meaning"));
                            values.put("book_id", row.getInt("book_id"));
                            values.put("book_name", row.getString("book_name"));
                            database.insertWithOnConflict("word_meaning", null, values,
                                    SQLiteDatabase.CONFLICT_REPLACE);
                            rows++;
                        } catch (Exception badRow) {
                            Log.w(TAG, "word meaning row skipped: " + badRow.getMessage());
                        }
                    }
                }
                database.setTransactionSuccessful();
            } catch (IOException e) {
                // unrecorded on purpose: the next launch reads it again
                throw new IllegalStateException("seed/word_meaning.jsonl.gz: " + e.getMessage(), e);
            } finally {
                database.endTransaction();
            }
            Log.i(TAG, "word meanings seeded: " + rows + " rows");
            return true;
        }

        /**
         * Loads seed/asbab.jsonl.gz when the build carries it. The asset is optional: a
         * build without it simply has no occasions of revelation, and the ayah sheet
         * hides the entry instead of showing an empty panel.
         */
        private boolean seedAsbab(SQLiteDatabase database) {
            if (!assetExists("seed/asbab.jsonl.gz")) {
                Log.w(TAG, "no seed/asbab.jsonl.gz in this build");
                return false;
            }
            // a retry after a failed read starts from a clean table, so a step that runs
            // twice cannot duplicate rows
            database.delete("asbab", null, null);
            int rows = 0;
            database.beginTransaction();
            try {
                try (BufferedReader reader = openGzip("seed/asbab.jsonl.gz")) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty()) {
                            continue;
                        }
                        // one report per line, either an object or a five-field array:
                        // surah, ayah, book_id, book_name, text
                        try {
                            ContentValues values = new ContentValues();
                            if (line.charAt(0) == '{') {
                                JSONObject row = new JSONObject(line);
                                values.put("surah", row.getInt("surah"));
                                values.put("ayah", row.getInt("ayah"));
                                values.put("book_id", row.getInt("book_id"));
                                values.put("book_name", row.getString("book_name"));
                                values.put("text", row.getString("text"));
                            } else {
                                JSONArray row = new JSONArray(line);
                                values.put("surah", row.getInt(0));
                                values.put("ayah", row.getInt(1));
                                values.put("book_id", row.getInt(2));
                                values.put("book_name", row.getString(3));
                                values.put("text", row.getString(4));
                            }
                            database.insertWithOnConflict("asbab", null, values, SQLiteDatabase.CONFLICT_REPLACE);
                            rows++;
                        } catch (Exception badRow) {
                            // a malformed line must not take the whole reader down
                            Log.w(TAG, "asbab row skipped: " + badRow.getMessage());
                        }
                    }
                }
                database.setTransactionSuccessful();
            } catch (IOException e) {
                // the file could not be read to the end; leave the step unrecorded so the
                // next launch reads it again
                throw new IllegalStateException("seed/asbab.jsonl.gz: " + e.getMessage(), e);
            } finally {
                database.endTransaction();
            }
            Log.i(TAG, "asbab seeded: " + rows + " rows");
            return true;
        }

        private boolean assetExists(String path) {
            return assetPresent(context.getAssets(), path);
        }

        /**
         * Runs once per launch, before anything reads the database. Every seed step that
         * has not completed yet is run and then recorded in seed_step; a step that
         * succeeds is never run again, and a step that fails is retried on the next
         * launch instead of being lost behind a database version stamp.
         */
        void ensureSeeded() {
            if (seeding) {
                return;
            }
            seeding = true;
            try {
                ensureSeeded(getWritableDatabase());
            } catch (Exception e) {
                Log.e(TAG, "seed check failed", e);
            } finally {
                seeding = false;
            }
        }

        private void ensureSeeded(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE IF NOT EXISTS seed_step (name TEXT PRIMARY KEY,"
                    + " done_at INTEGER NOT NULL)");
            createAsbab(database);
            createWordMeaning(database);
            database.beginTransaction();
            try {
                runStep(database, "suras", () -> seedSuras(database));
                runStep(database, "ayahs", () -> seedAyahs(database));
                runStep(database, "tajweed classes", () -> seedClasses(database));
                runStep(database, "tafsir sources", () -> seedSources(database));
                runStep(database, "hadith bundled", () -> seedBundledHadith(database));
                runStep(database, "pages", () -> seedPages(database));
                runStep(database, "asbab", () -> seedAsbab(database));
                runStep(database, "word meanings", () -> seedWordMeaning(database));
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
            Log.i(TAG, "seed state: suras=" + rowCount(database, "sura")
                    + " ayahs=" + rowCount(database, "ayah")
                    + " pages=" + rowCount(database, "page")
                    + " asbab=" + rowCount(database, "asbab")
                    + " word_meaning=" + rowCount(database, "word_meaning"));
        }

        /** A seed step reports whether it had data; false means try again next launch. */
        private interface SeedStep {
            boolean run();
        }

        /**
         * Bukhari and Muslim ship inside the APK as gzipped packs, so they are there on the
         * first launch with no network. The step is marked done, so a book he deletes later
         * is not silently restored on the next launch; he can download it again from the
         * books screen like the others. Returns true only when both packs are actually in
         * filesDir afterwards, so a failed copy is retried on the next launch instead of
         * being recorded as done.
         */
        private boolean seedBundledHadith(SQLiteDatabase database) {
            File dir = new File(context.getFilesDir(), "hadith");
            if (!dir.exists() && !dir.mkdirs()) {
                Log.d(TAG, "seed hadith: no files directory");
                return false;
            }
            String[] ids = {"bukhari", "muslim"};
            boolean allPresent = true;
            for (String id : ids) {
                File target = new File(dir, id + ".jsonl.gz");
                boolean present = target.isFile() && target.length() > 0;
                try (InputStream in = present ? null
                        : context.getAssets().open("hadith/" + id + ".jsonl");
                     java.io.OutputStream out = present ? null
                             : new java.io.FileOutputStream(target)) {
                    if (!present) {
                        byte[] buffer = new byte[16384];
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                    }
                } catch (Exception e) {
                    Log.d(TAG, "seed hadith " + id + ": " + e.getMessage());
                    target.delete();
                }
                if (!target.isFile() || target.length() <= 0) {
                    Log.w(TAG, "seed hadith " + id + ": pack missing, will retry");
                    allPresent = false;
                    continue;
                }
                ContentValues values = new ContentValues();
                values.put("id", id);
                values.put("name_ar", "bukhari".equals(id) ? "صحيح البخاري" : "صحيح مسلم");
                values.put("bytes", target.length());
                values.put("installed_at", System.currentTimeMillis());
                database.insertWithOnConflict("hadith_installed", null, values,
                        SQLiteDatabase.CONFLICT_REPLACE);
                Log.d(TAG, "seed hadith " + id + " " + target.length() + " bytes");
            }
            return allPresent;
        }

        private void runStep(SQLiteDatabase database, String name, SeedStep step) {
            if (isSeeded(database, name)) {
                Log.d(TAG, "seed step already done: " + name);
                return;
            }
            try {
                if (!step.run()) {
                    Log.w(TAG, "seed step has no data yet, will retry: " + name);
                    return;
                }
                ContentValues done = new ContentValues();
                done.put("name", name);
                done.put("done_at", System.currentTimeMillis());
                database.insertWithOnConflict("seed_step", null, done,
                        SQLiteDatabase.CONFLICT_REPLACE);
                Log.i(TAG, "seed step done: " + name);
            } catch (Exception e) {
                // the next launch tries this step again
                Log.e(TAG, "seed step failed, will retry: " + name, e);
            }
        }

        private boolean isSeeded(SQLiteDatabase database, String name) {
            try (Cursor cursor = database.rawQuery(
                    "SELECT 1 FROM seed_step WHERE name = ? LIMIT 1", new String[]{name})) {
                return cursor.moveToFirst();
            } catch (Exception e) {
                return false;
            }
        }

        /**
         * Adopts the tables an earlier version already filled, so the upgrade records
         * them as done instead of reading six thousand ayahs again.
         */
        private void markExistingSeeds(SQLiteDatabase database) {
            String[] names = {"suras", "ayahs", "tajweed classes", "tafsir sources", "pages",
                    "asbab", "word meanings"};
            String[] tables = {"sura", "ayah", "tajweed_class", "tafsir_source", "page", "asbab",
                    "word_meaning"};
            for (int i = 0; i < names.length; i++) {
                if (rowCount(database, tables[i]) > 0 && !isSeeded(database, names[i])) {
                    ContentValues done = new ContentValues();
                    done.put("name", names[i]);
                    done.put("done_at", System.currentTimeMillis());
                    database.insertWithOnConflict("seed_step", null, done,
                            SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
        }

        /** True when the Quran itself is missing, as opposed to one optional table. */
        boolean coreDataMissing() {
            SQLiteDatabase database = getReadableDatabase();
            return rowCount(database, "sura") == 0
                    || rowCount(database, "ayah") == 0
                    || rowCount(database, "page") == 0;
        }

        private int rowCount(SQLiteDatabase database, String table) {
            try (Cursor cursor = database.rawQuery("SELECT COUNT(*) FROM " + table, null)) {
                return cursor.moveToFirst() ? cursor.getInt(0) : 0;
            } catch (Exception e) {
                return 0;
            }
        }

        private boolean seedSuras(SQLiteDatabase database) {
            try (BufferedReader reader = openGzip("seed/suras.jsonl.gz")) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    JSONArray row = new JSONArray(line);
                    ContentValues values = new ContentValues();
                    values.put("id", row.getInt(0));
                    values.put("name_ar", row.getString(1));
                    values.put("name_en", row.getString(2));
                    values.put("ayah_count", row.getInt(3));
                    values.put("revelation", row.getString(4));
                    values.put("has_basmalah", row.getInt(5));
                    values.put("first_ayah_id", row.getInt(6));
                    database.insertWithOnConflict("sura", null, values, SQLiteDatabase.CONFLICT_REPLACE);
                }
            } catch (Exception e) {
                throw new IllegalStateException("seed/suras.jsonl.gz: " + e.getMessage(), e);
            }
            return true;
        }

        private boolean seedAyahs(SQLiteDatabase database) {
            try (BufferedReader reader = openGzip("seed/ayahs.jsonl.gz")) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    JSONArray row = new JSONArray(line);
                    ContentValues values = new ContentValues();
                    values.put("id", row.getInt(0));
                    values.put("sura", row.getInt(1));
                    values.put("ayah", row.getInt(2));
                    values.put("juz", row.getInt(3));
                    values.put("hizb", row.getInt(4));
                    values.put("rub", row.getInt(5));
                    values.put("page", row.getInt(6));
                    values.put("sajda", row.getInt(7));
                    values.put("tajweed", row.getString(8));
                    values.put("text", row.getString(9));
                    database.insertWithOnConflict("ayah", null, values, SQLiteDatabase.CONFLICT_REPLACE);
                }
            } catch (Exception e) {
                throw new IllegalStateException("seed/ayahs.jsonl.gz: " + e.getMessage(), e);
            }
            return true;
        }

        private boolean seedClasses(SQLiteDatabase database) {
            try (BufferedReader reader = openGzip("seed/tajweed_classes.jsonl.gz")) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    JSONArray row = new JSONArray(line);
                    ContentValues values = new ContentValues();
                    values.put("id", row.getInt(0));
                    values.put("name_ar", row.getString(1));
                    values.put("name_en", row.getString(2));
                    values.put("color", row.getString(3));
                    values.put("priority", row.getInt(4));
                    database.insertWithOnConflict("tajweed_class", null, values, SQLiteDatabase.CONFLICT_REPLACE);
                }
            } catch (Exception e) {
                throw new IllegalStateException("seed/tajweed_classes.jsonl.gz: " + e.getMessage(), e);
            }
            return true;
        }

        private boolean seedPages(SQLiteDatabase database) {
            try (BufferedReader reader = openGzip("seed/pages.jsonl.gz")) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    JSONArray row = new JSONArray(line);
                    ContentValues values = new ContentValues();
                    values.put("id", row.getInt(0));
                    values.put("juz", row.getInt(1));
                    values.put("first_sura", row.getInt(2));
                    values.put("last_sura", row.getInt(3));
                    int page = row.getInt(0);
                    values.put("first_ayah", firstAyahOfPageFromSeed(database, page));
                    values.put("slots", row.getJSONArray(4).toString());
                    database.insertWithOnConflict("page", null, values, SQLiteDatabase.CONFLICT_REPLACE);
                }
            } catch (Exception e) {
                throw new IllegalStateException("seed/pages.jsonl.gz: " + e.getMessage(), e);
            }
            return true;
        }

        // Takes the database being upgraded rather than calling getReadableDatabase():
        // inside onUpgrade that call re-enters getDatabase and throws.
        private int firstAyahOfPageFromSeed(SQLiteDatabase database, int page) {
            try (Cursor cursor = database.rawQuery(
                    "SELECT id FROM ayah WHERE page = ? ORDER BY id LIMIT 1",
                    new String[]{String.valueOf(page)})) {
                if (cursor.moveToFirst()) {
                    return cursor.getInt(0);
                }
            }
            return 1;
        }

        private boolean seedSources(SQLiteDatabase database) {
            try (BufferedReader reader = openGzip("seed/tafsir_sources.jsonl.gz")) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    JSONArray row = new JSONArray(line);
                    ContentValues values = new ContentValues();
                    values.put("id", row.getString(0));
                    values.put("name_ar", row.getString(1));
                    values.put("name_en", row.getString(2));
                    values.put("author_ar", row.getString(3));
                    values.put("sort_order", row.getInt(4));
                    database.insertWithOnConflict("tafsir_source", null, values, SQLiteDatabase.CONFLICT_REPLACE);
                }
            } catch (Exception e) {
                throw new IllegalStateException("seed/tafsir_sources.jsonl.gz: " + e.getMessage(), e);
            }
            return true;
        }

        private BufferedReader openGzip(String assetPath) throws IOException {
            return openAssetReader(context.getAssets(), assetPath);
        }

        // ---- queries

        List<Sura> suras() {
            List<Sura> out = new ArrayList<>(114);
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, name_ar, ayah_count, revelation, has_basmalah FROM sura ORDER BY id", null)) {
                while (cursor.moveToNext()) {
                    Sura sura = new Sura();
                    sura.id = cursor.getInt(0);
                    sura.nameAr = cursor.getString(1);
                    sura.ayahCount = cursor.getInt(2);
                    sura.revelation = cursor.getString(3);
                    sura.hasBasmalah = cursor.getInt(4) == 1;
                    out.add(sura);
                }
            }
            return out;
        }

        Sura sura(int id) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, name_ar, ayah_count, revelation, has_basmalah FROM sura WHERE id = ?",
                    new String[]{String.valueOf(id)})) {
                if (cursor.moveToFirst()) {
                    Sura sura = new Sura();
                    sura.id = cursor.getInt(0);
                    sura.nameAr = cursor.getString(1);
                    sura.ayahCount = cursor.getInt(2);
                    sura.revelation = cursor.getString(3);
                    sura.hasBasmalah = cursor.getInt(4) == 1;
                    return sura;
                }
            }
            return null;
        }

        String suraName(int id) {
            Sura sura = sura(id);
            return sura != null ? sura.nameAr : "";
        }

        List<Ayah> ayahs(int sura) {
            List<Ayah> out = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, sura, ayah, juz, hizb, page, sajda, tajweed, text FROM ayah"
                            + " WHERE sura = ? ORDER BY ayah", new String[]{String.valueOf(sura)})) {
                while (cursor.moveToNext()) {
                    out.add(readAyah(cursor));
                }
            }
            return out;
        }

        Ayah ayah(int sura, int ayah) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, sura, ayah, juz, hizb, page, sajda, tajweed, text FROM ayah"
                            + " WHERE sura = ? AND ayah = ? LIMIT 1",
                    new String[]{String.valueOf(sura), String.valueOf(ayah)})) {
                if (cursor.moveToFirst()) {
                    return readAyah(cursor);
                }
            }
            return null;
        }

        /**
         * The gloss covering this word, preferring book 1 and falling back to book 2.
         * Null when the word has no gloss.
         */
        WordMeaning wordMeaning(int sura, int ayah, int word) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT book_id, book_name, meaning, word_from, word_to FROM word_meaning"
                            + " WHERE surah = ? AND ayah = ? AND word_from <= ? AND word_to >= ?"
                            + " ORDER BY book_id LIMIT 1",
                    new String[]{String.valueOf(sura), String.valueOf(ayah),
                            String.valueOf(word), String.valueOf(word)})) {
                if (cursor.moveToFirst()) {
                    WordMeaning out = new WordMeaning();
                    out.bookId = cursor.getInt(0);
                    out.bookName = cursor.getString(1);
                    out.meaning = cursor.getString(2);
                    out.from = cursor.getInt(3);
                    out.to = cursor.getInt(4);
                    return out;
                }
            }
            return null;
        }

        /** The stored Uthmani text of one ayah, which is what word positions count over. */
        String ayahText(int sura, int ayah) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT text FROM ayah WHERE sura = ? AND ayah = ? LIMIT 1",
                    new String[]{String.valueOf(sura), String.valueOf(ayah)})) {
                return cursor.moveToFirst() ? cursor.getString(0) : null;
            }
        }

        /** Every report filed under this ayah, الواحدي first. */
        List<Asbab> asbab(int sura, int ayah) {
            List<Asbab> out = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT book_id, book_name, text FROM asbab WHERE surah = ? AND ayah = ?"
                            + " ORDER BY book_id, book_name",
                    new String[]{String.valueOf(sura), String.valueOf(ayah)})) {
                while (cursor.moveToNext()) {
                    Asbab item = new Asbab();
                    item.bookId = cursor.getInt(0);
                    item.bookName = cursor.getString(1);
                    item.text = cursor.getString(2);
                    out.add(item);
                }
            }
            return out;
        }

        Ayah ayahById(int id) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, sura, ayah, juz, hizb, page, sajda, tajweed, text FROM ayah"
                            + " WHERE id = ? LIMIT 1", new String[]{String.valueOf(id)})) {
                if (cursor.moveToFirst()) {
                    return readAyah(cursor);
                }
            }
            return null;
        }

        private Ayah readAyah(Cursor cursor) {
            Ayah ayah = new Ayah();
            ayah.id = cursor.getInt(0);
            ayah.sura = cursor.getInt(1);
            ayah.ayah = cursor.getInt(2);
            ayah.juz = cursor.getInt(3);
            ayah.hizb = cursor.getInt(4);
            ayah.page = cursor.getInt(5);
            ayah.sajda = cursor.getInt(6) == 1;
            ayah.tajweed = cursor.getString(7);
            ayah.text = cursor.getString(8);
            return ayah;
        }

        List<TajweedClass> tajweedClasses() {
            List<TajweedClass> out = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, name_ar, color FROM tajweed_class ORDER BY priority", null)) {
                while (cursor.moveToNext()) {
                    TajweedClass item = new TajweedClass();
                    item.id = cursor.getInt(0);
                    item.nameAr = cursor.getString(1);
                    item.color = cursor.getString(2);
                    out.add(item);
                }
            }
            return out;
        }

        List<TafsirSource> tafsirSources() {
            List<TafsirSource> out = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, name_ar FROM tafsir_source ORDER BY sort_order", null)) {
                while (cursor.moveToNext()) {
                    TafsirSource item = new TafsirSource();
                    item.id = cursor.getString(0);
                    item.nameAr = cursor.getString(1);
                    out.add(item);
                }
            }
            return out;
        }

        /**
         * What the user downloaded, so the library knows on the next launch. The table is
         * created on every open rather than in a version bump: a new table changes nothing
         * the existing seed depends on, and this way an install from before this feature
         * gets it without a migration.
         */
        void ensureHadithInstalled() {
            getWritableDatabase().execSQL("CREATE TABLE IF NOT EXISTS hadith_installed ("
                    + "id TEXT PRIMARY KEY, name_ar TEXT NOT NULL, bytes INTEGER NOT NULL,"
                    + " installed_at INTEGER NOT NULL)");
        }

        Set<String> installedHadithIds() {
            Set<String> out = new HashSet<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id FROM hadith_installed", null)) {
                while (cursor.moveToNext()) {
                    out.add(cursor.getString(0));
                }
            }
            return out;
        }

        void addInstalledHadith(String id, String nameAr, long bytes) {
            ContentValues values = new ContentValues();
            values.put("id", id);
            values.put("name_ar", nameAr);
            values.put("bytes", bytes);
            values.put("installed_at", System.currentTimeMillis());
            getWritableDatabase().insertWithOnConflict("hadith_installed", null, values,
                    SQLiteDatabase.CONFLICT_REPLACE);
        }

        void removeInstalledHadith(String id) {
            getWritableDatabase().delete("hadith_installed", "id = ?", new String[]{id});
        }

        /** The commentaries the user downloaded; one row per book whose sharh is on disk. */
        void ensureSharhInstalled() {
            getWritableDatabase().execSQL("CREATE TABLE IF NOT EXISTS sharh_installed ("
                    + "id TEXT PRIMARY KEY, title_ar TEXT NOT NULL, author_ar TEXT NOT NULL,"
                    + " bytes INTEGER NOT NULL, installed_at INTEGER NOT NULL)");
        }

        Set<String> installedSharhIds() {
            Set<String> out = new HashSet<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id FROM sharh_installed", null)) {
                while (cursor.moveToNext()) {
                    out.add(cursor.getString(0));
                }
            }
            return out;
        }

        void addInstalledSharh(String id, String titleAr, String authorAr, long bytes) {
            ContentValues values = new ContentValues();
            values.put("id", id);
            values.put("title_ar", titleAr);
            values.put("author_ar", authorAr);
            values.put("bytes", bytes);
            values.put("installed_at", System.currentTimeMillis());
            getWritableDatabase().insertWithOnConflict("sharh_installed", null, values,
                    SQLiteDatabase.CONFLICT_REPLACE);
        }

        void removeInstalledSharh(String id) {
            getWritableDatabase().delete("sharh_installed", "id = ?", new String[]{id});
        }

        /**
         * Ayahs whose text matches a normalised query. The Quran is small enough that the
         * scan is done here rather than in a stored column: 6236 rows, normalised as they are
         * read, so the ayah table keeps the Uthmani text untouched.
         */
        List<Object[]> searchAyahs(String normalized, int limit) {
            List<Object[]> out = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT sura, ayah, text FROM ayah", null)) {
                while (cursor.moveToNext()) {
                    String text = cursor.getString(2);
                    if (text != null && normalizeArabic(text).contains(normalized)) {
                        out.add(new Object[]{cursor.getInt(0), cursor.getInt(1), text});
                        if (out.size() >= limit) {
                            break;
                        }
                    }
                }
            }
            return out;
        }

        void ensureTafsirInstalled() {
            getWritableDatabase().execSQL("CREATE TABLE IF NOT EXISTS tafsir_installed ("
                    + "id TEXT PRIMARY KEY, name_ar TEXT NOT NULL, author_ar TEXT NOT NULL,"
                    + " bytes INTEGER NOT NULL, installed_at INTEGER NOT NULL)");
        }

        Set<String> installedTafsirIds() {
            Set<String> out = new HashSet<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id FROM tafsir_installed", null)) {
                while (cursor.moveToNext()) {
                    out.add(cursor.getString(0));
                }
            }
            return out;
        }

        /**
         * Records a finished download and adds it to the sources the tafsir sheet reads, so
         * a downloaded tafsir sits beside the six bundled ones in the sheet and in the
         * comparison without any other change.
         */
        void addInstalledTafsir(String id, String nameAr, String authorAr, long bytes) {
            SQLiteDatabase database = getWritableDatabase();
            ContentValues values = new ContentValues();
            values.put("id", id);
            values.put("name_ar", nameAr);
            values.put("author_ar", authorAr);
            values.put("bytes", bytes);
            values.put("installed_at", System.currentTimeMillis());
            database.insertWithOnConflict("tafsir_installed", null, values,
                    SQLiteDatabase.CONFLICT_REPLACE);

            ContentValues source = new ContentValues();
            source.put("id", id);
            source.put("name_ar", nameAr);
            source.put("name_en", id);
            source.put("author_ar", authorAr);
            source.put("sort_order", 100 + installedTafsirIds().size());
            database.insertWithOnConflict("tafsir_source", null, source,
                    SQLiteDatabase.CONFLICT_REPLACE);
        }

        void removeInstalledTafsir(String id) {
            SQLiteDatabase database = getWritableDatabase();
            database.delete("tafsir_installed", "id = ?", new String[]{id});
            database.delete("tafsir_source", "id = ?", new String[]{id});
        }

        PageData page(int page) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT p.id, p.juz, p.first_sura, p.last_sura, p.slots, s.name_ar"
                            + " FROM page p JOIN sura s ON s.id = p.first_sura WHERE p.id = ?",
                    new String[]{String.valueOf(page)})) {
                if (cursor.moveToFirst()) {
                    PageData data = new PageData();
                    data.page = cursor.getInt(0);
                    data.juz = cursor.getInt(1);
                    data.firstSura = cursor.getInt(2);
                    data.lastSura = cursor.getInt(3);
                    data.slotsJson = cursor.getString(4);
                    data.suraName = cursor.getString(5);
                    return data;
                }
            }
            return null;
        }

        Ayah firstAyahOfPage(int page) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT id, sura, ayah, juz, hizb, page, sajda, tajweed, text FROM ayah"
                            + " WHERE page = ? ORDER BY id LIMIT 1",
                    new String[]{String.valueOf(page)})) {
                if (cursor.moveToFirst()) {
                    return readAyah(cursor);
                }
            }
            return null;
        }

        ReadingState readingState() {
            ReadingState state = new ReadingState();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT sura, ayah FROM reading_state WHERE id = 1", null)) {
                if (cursor.moveToFirst()) {
                    state.sura = cursor.getInt(0);
                    state.ayah = cursor.getInt(1);
                }
            }
            return state;
        }

        void saveReadingState(int sura, int ayah, int page) {
            ContentValues values = new ContentValues();
            values.put("id", 1);
            values.put("sura", sura);
            values.put("ayah", ayah);
            values.put("page", page);
            values.put("updated_at", System.currentTimeMillis());
            getWritableDatabase().insertWithOnConflict("reading_state", null, values,
                    SQLiteDatabase.CONFLICT_REPLACE);
        }

        /** The first ayah printed on a page: where the memorisation mode starts. */
        Ayah firstAyahOnPage(int page) {
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT sura, ayah FROM ayah WHERE page = ? ORDER BY sura, ayah LIMIT 1",
                    new String[]{String.valueOf(page)})) {
                if (cursor.moveToNext()) {
                    return ayah(cursor.getInt(0), cursor.getInt(1));
                }
            }
            return null;
        }

        /**
         * The ayahs of this sura that carry a saved mark, with the same notion of "saved" the
         * bookmarks list uses.
         *
         * The list is "SELECT b.sura, b.ayah, s.name_ar FROM bookmark b JOIN sura s ON
         * s.id = b.sura", with no filter on kind. This query used to add "AND kind = 0" while
         * the ayah sheet's other control saves kind 1, so an ayah saved with that control
         * appeared in the list and was invisible to the page. Both now mean the same thing.
         */
        Set<Integer> bookmarkedAyahs(int sura) {
            Set<Integer> out = new HashSet<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT DISTINCT ayah FROM bookmark WHERE sura = ?",
                    new String[]{String.valueOf(sura)})) {
                while (cursor.moveToNext()) {
                    out.add(cursor.getInt(0));
                }
            }
            return out;
        }

        boolean toggleBookmark(int sura, int ayah, int kind) {
            SQLiteDatabase database = getWritableDatabase();
            try (Cursor cursor = database.rawQuery(
                    "SELECT id FROM bookmark WHERE sura = ? AND ayah = ? AND kind = ?",
                    new String[]{String.valueOf(sura), String.valueOf(ayah), String.valueOf(kind)})) {
                if (cursor.moveToFirst()) {
                    database.delete("bookmark", "sura = ? AND ayah = ? AND kind = ?",
                            new String[]{String.valueOf(sura), String.valueOf(ayah), String.valueOf(kind)});
                    Log.d(TAG, "BMK delete sura=" + sura + " ayah=" + ayah + " kind=" + kind
                            + " nowMarked=" + bookmarkedAyahs(sura).size());
                    return false;
                }
            }
            ContentValues values = new ContentValues();
            values.put("sura", sura);
            values.put("ayah", ayah);
            values.put("kind", kind);
            values.put("created_at", System.currentTimeMillis());
            long rowId = database.insertWithOnConflict("bookmark", null, values,
                    SQLiteDatabase.CONFLICT_REPLACE);
            Log.d(TAG, "BMK save sura=" + sura + " ayah=" + ayah + " kind=" + kind
                    + " rowId=" + rowId + " nowMarked=" + bookmarkedAyahs(sura).size());
            return true;
        }

        List<Bookmark> bookmarks() {
            List<Bookmark> out = new ArrayList<>();
            try (Cursor cursor = getReadableDatabase().rawQuery(
                    "SELECT b.sura, b.ayah, s.name_ar FROM bookmark b JOIN sura s ON s.id = b.sura"
                            + " ORDER BY b.sura, b.ayah", null)) {
                while (cursor.moveToNext()) {
                    Bookmark bookmark = new Bookmark();
                    bookmark.sura = cursor.getInt(0);
                    bookmark.ayah = cursor.getInt(1);
                    bookmark.suraName = cursor.getString(2);
                    out.add(bookmark);
                }
            }
            return out;
        }
    }

    // ------------------------------------------------------------- adapters

    static class RowAdapter extends RecyclerView.Adapter<RowAdapter.VH> {

        private final List<Row> rows;
        private final DbHelper db;

        RowAdapter(List<Row> rows, DbHelper db) {
            this.rows = rows;
            this.db = db;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_sura, parent, false);
            return new VH(view);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            Row row = rows.get(position);
            holder.number.setText(row.number);
            holder.title.setText(row.title);
            holder.meta.setText(row.meta);
            holder.side.setText(row.side);
            holder.readCheck.setOnCheckedChangeListener(null);
            holder.readCheck.setVisibility(View.GONE);
            holder.readCheck.setChecked(false);
            float density = holder.itemView.getResources().getDisplayMetrics().density;
            if (row.nextBookButton) {
                holder.number.setVisibility(View.GONE);
                holder.meta.setVisibility(View.GONE);
                holder.side.setVisibility(View.GONE);
                holder.title.setGravity(Gravity.CENTER);
                holder.title.setTextColor(androidx.core.content.res.ResourcesCompat.getColor(
                        holder.itemView.getResources(), R.color.white, null));
                holder.title.setTextSize(15f);
                holder.title.setTypeface(null, Typeface.BOLD);
                holder.itemView.setBackgroundResource(R.drawable.bg_library_button);
                int horizontal = Math.round(16f * density);
                int vertical = Math.round(14f * density);
                holder.itemView.setPaddingRelative(horizontal, vertical, horizontal, vertical);
                ViewGroup.MarginLayoutParams itemParams =
                        (ViewGroup.MarginLayoutParams) holder.itemView.getLayoutParams();
                int margin = Math.round(16f * density);
                int verticalMargin = Math.round(8f * density);
                itemParams.setMargins(margin, verticalMargin, margin, verticalMargin);
                holder.itemView.setLayoutParams(itemParams);
                LinearLayout titleColumn = (LinearLayout) holder.title.getParent();
                LinearLayout.LayoutParams titleParams =
                        (LinearLayout.LayoutParams) titleColumn.getLayoutParams();
                titleParams.setMarginStart(0);
                titleColumn.setLayoutParams(titleParams);
            } else {
                holder.number.setVisibility(View.VISIBLE);
                holder.meta.setVisibility(View.VISIBLE);
                holder.side.setVisibility(View.VISIBLE);
                holder.title.setGravity(Gravity.TOP | Gravity.START);
                holder.title.setTextColor(androidx.core.content.res.ResourcesCompat.getColor(
                        holder.itemView.getResources(), R.color.cream, null));
                holder.title.setTextSize(17f);
                holder.title.setTypeface(null, Typeface.NORMAL);
                holder.meta.setTextColor(androidx.core.content.res.ResourcesCompat.getColor(
                        holder.itemView.getResources(), R.color.sage, null));
                holder.side.setTextColor(androidx.core.content.res.ResourcesCompat.getColor(
                        holder.itemView.getResources(), R.color.sage, null));
                holder.number.setTextColor(androidx.core.content.res.ResourcesCompat.getColor(
                        holder.itemView.getResources(), R.color.gold_bright, null));
                holder.itemView.setBackground(holder.normalBackground);
                int horizontal = Math.round(16f * density);
                int vertical = Math.round(12f * density);
                holder.itemView.setPaddingRelative(horizontal, vertical, horizontal, vertical);
                ViewGroup.MarginLayoutParams itemParams =
                        (ViewGroup.MarginLayoutParams) holder.itemView.getLayoutParams();
                itemParams.setMargins(0, 0, 0, 0);
                holder.itemView.setLayoutParams(itemParams);
                LinearLayout titleColumn = (LinearLayout) holder.title.getParent();
                LinearLayout.LayoutParams titleParams =
                        (LinearLayout.LayoutParams) titleColumn.getLayoutParams();
                titleParams.setMarginStart(Math.round(14f * density));
                titleColumn.setLayoutParams(titleParams);
            }
            if (!row.nextBookButton && row.readKind != null && row.readCollectionId != null
                    && row.readItemId != null && !row.readItemId.isEmpty()) {
                holder.readCheck.setVisibility(View.VISIBLE);
                holder.readCheck.setChecked(db.isReadItemMarked(
                        row.readKind, row.readCollectionId, row.readItemId));
                holder.readCheck.setOnCheckedChangeListener((button, marked) ->
                        db.setReadItemMarked(row.readKind, row.readCollectionId,
                                row.readItemId, marked));
            }
            holder.itemView.setOnClickListener(v -> {
                if (row.action != null) {
                    row.action.run();
                }
            });
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            final TextView number;
            final TextView title;
            final TextView meta;
            final TextView side;
            final CheckBox readCheck;
            final android.graphics.drawable.Drawable normalBackground;

            VH(View view) {
                super(view);
                normalBackground = view.getBackground();
                number = view.findViewById(R.id.sura_number);
                title = view.findViewById(R.id.sura_name);
                meta = view.findViewById(R.id.sura_meta);
                side = view.findViewById(R.id.sura_side);
                readCheck = view.findViewById(R.id.read_item_check);
            }
        }
    }

    /**
     * Ayah rows for the reader. Colours are applied here, from the segments stored
     * with each ayah, so the tajweed colouring is always on and never recomputed.
     */
    static class AyahAdapter extends RecyclerView.Adapter<AyahAdapter.VH> {

        private final List<Ayah> ayahs;
        private final Set<Integer> bookmarked;
        private final Map<Integer, Integer> colors;
        private final Typeface typeface;
        private final AyahActions listener;

        AyahAdapter(List<Ayah> ayahs, Set<Integer> bookmarked,
                    Map<Integer, Integer> colors, Typeface typeface, AyahActions listener) {
            this.ayahs = ayahs;
            this.bookmarked = new HashSet<>(bookmarked);
            this.colors = colors;
            this.typeface = typeface;
            this.listener = listener;
        }

        void setBookmarked(int ayah, boolean saved) {
            if (saved) {
                bookmarked.add(ayah);
            } else {
                bookmarked.remove(ayah);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_ayah, parent, false);
            return new VH(view);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            Ayah ayah = ayahs.get(position);
            holder.text.setTypeface(typeface);
            holder.text.setText(Tajweed.colorize(ayah.text, ayah.tajweed, colors));

            boolean basmala = ayah.ayah == 0;
            holder.badge.setVisibility(basmala ? View.GONE : View.VISIBLE);
            holder.badge.setText(arabic(ayah.ayah));
            holder.badge.setBackgroundResource(bookmarked.contains(ayah.ayah)
                    ? R.drawable.bg_badge_saved : R.drawable.bg_badge);
            holder.text.setGravity(basmala ? android.view.Gravity.CENTER : android.view.Gravity.START);

            if (basmala) {
                holder.meta.setVisibility(View.GONE);
                holder.tafsir.setVisibility(View.GONE);
                holder.save.setVisibility(View.GONE);
                holder.copy.setVisibility(View.GONE);
                holder.share.setVisibility(View.GONE);
                return;
            }

            holder.meta.setVisibility(View.VISIBLE);
            holder.tafsir.setVisibility(View.VISIBLE);
            holder.save.setVisibility(View.VISIBLE);
            holder.copy.setVisibility(View.VISIBLE);
            holder.share.setVisibility(View.VISIBLE);

            StringBuilder meta = new StringBuilder();
            meta.append("صفحة ").append(arabic(ayah.page));
            meta.append(" · جزء ").append(arabic(ayah.juz));
            if (ayah.sajda) {
                meta.append(" · ۩ سجدة");
            }
            holder.meta.setText(meta.toString());
            holder.save.setText(bookmarked.contains(ayah.ayah) ? "محفوظة" : "حفظ");

            holder.tafsir.setOnClickListener(v -> listener.onTafsir(ayah));
            holder.save.setOnClickListener(v -> listener.onToggleBookmark(ayah, holder.getBindingAdapterPosition()));
            holder.copy.setOnClickListener(v -> listener.onCopy(ayah));
            holder.share.setOnClickListener(v -> listener.onShare(ayah));
            holder.badge.setOnClickListener(v -> listener.onTafsir(ayah));
        }

        @Override
        public int getItemCount() {
            return ayahs.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            final TextView text;
            final TextView badge;
            final TextView meta;
            final TextView tafsir;
            final TextView save;
            final TextView copy;
            final TextView share;

            VH(View view) {
                super(view);
                text = view.findViewById(R.id.ayah_text);
                badge = view.findViewById(R.id.ayah_badge);
                meta = view.findViewById(R.id.ayah_meta);
                tafsir = view.findViewById(R.id.ayah_tafsir);
                save = view.findViewById(R.id.ayah_save);
                copy = view.findViewById(R.id.ayah_copy);
                share = view.findViewById(R.id.ayah_share);
            }
        }
    }

    // ---------------------------------------------------------------- prayer times

    /** Wires the home hero: the six times, the next prayer, the countdown and the date. */
    private void bindPrayerHero(View home) {
        prayerHero = home.findViewById(R.id.prayer_hero);
        if (prayerHero == null) {
            return;
        }
        ImageView backdrop = prayerHero.findViewById(R.id.prayer_hero_image);
        // An artwork dropped in as res/drawable/prayer_backdrop fills the block. Without it
        // the block keeps its own field, so there is never a broken or empty hero.
        int artwork = getResources().getIdentifier("prayer_backdrop", "drawable", getPackageName());
        if (artwork != 0) {
            backdrop.setImageResource(artwork);
            backdrop.setVisibility(View.VISIBLE);
        }
        // the pin is the refresh button: a tap asks for a new fix and recomputes the times
        prayerHero.findViewById(R.id.hero_place_row)
                .setOnClickListener(v -> refreshPrayerNow());
        fillPrayerRow();
        refreshPrayerHero();
        startPrayerTicker();
        resolvePrayerLocation();
    }

    private void fillPrayerRow() {
        LinearLayout row = prayerHero.findViewById(R.id.hero_prayers);
        if (row.getChildCount() > 0) {
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < PrayerTimes.NAMES.length; i++) {
            View item = inflater.inflate(R.layout.item_prayer, row, false);
            ((ImageView) item.findViewById(R.id.prayer_icon)).setImageResource(PRAYER_ICONS[i]);
            ((TextView) item.findViewById(R.id.prayer_name)).setText(PrayerTimes.NAMES[i]);
            row.addView(item);
        }
    }

    /** Recomputes today's six times and repaints the hero. */
    private void refreshPrayerHero() {
        if (prayerHero == null) {
            return;
        }
        Calendar now = Calendar.getInstance();
        int year = now.get(Calendar.YEAR);
        int month = now.get(Calendar.MONTH) + 1;
        int day = now.get(Calendar.DAY_OF_MONTH);
        prayerDay = year * 400 + month * 32 + day;
        prayerToday = PrayerTimes.forDay(prayerLat, prayerLng, year, month, day);

        LinearLayout row = prayerHero.findViewById(R.id.hero_prayers);
        for (int i = 0; i < row.getChildCount() && i < prayerToday.length; i++) {
            ((TextView) row.getChildAt(i).findViewById(R.id.prayer_time))
                    .setText(clockShort(prayerToday[i]));
        }
        TextView place = prayerHero.findViewById(R.id.hero_place);
        place.setText(prayerPlace.isEmpty() ? "موقعك الحالي" : prayerPlace);
        ((TextView) prayerHero.findViewById(R.id.hero_hijri))
                .setText(HijriDate.format(now.getTimeInMillis()));
        updateCountdown();
    }

    /** The next prayer and what is left of the wait, refreshed every second. */
    private void updateCountdown() {
        if (prayerHero == null || prayerToday == null) {
            return;
        }
        Calendar now = Calendar.getInstance();
        int dayKey = now.get(Calendar.YEAR) * 400 + (now.get(Calendar.MONTH) + 1) * 32
                + now.get(Calendar.DAY_OF_MONTH);
        if (dayKey != prayerDay) {
            refreshPrayerHero();
            return;
        }
        long millis = System.currentTimeMillis();
        int index = -1;
        int minutes = 0;
        long at = 0;
        for (int i = 0; i < prayerToday.length; i++) {
            long instant = PrayerTimes.instant(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1,
                    now.get(Calendar.DAY_OF_MONTH), prayerToday[i]);
            if (instant > millis) {
                index = i;
                minutes = prayerToday[i];
                at = instant;
                break;
            }
        }
        if (index < 0) {
            // past Isha: the next prayer is tomorrow's Fajr
            Calendar tomorrow = Calendar.getInstance();
            tomorrow.add(Calendar.DAY_OF_MONTH, 1);
            int[] next = PrayerTimes.forDay(prayerLat, prayerLng, tomorrow.get(Calendar.YEAR),
                    tomorrow.get(Calendar.MONTH) + 1, tomorrow.get(Calendar.DAY_OF_MONTH));
            index = PrayerTimes.FAJR;
            minutes = next[PrayerTimes.FAJR];
            at = PrayerTimes.instant(tomorrow.get(Calendar.YEAR), tomorrow.get(Calendar.MONTH) + 1,
                    tomorrow.get(Calendar.DAY_OF_MONTH), minutes);
        }
        ((TextView) prayerHero.findViewById(R.id.hero_next_name)).setText(PrayerTimes.NAMES[index]);
        ((TextView) prayerHero.findViewById(R.id.hero_next_time)).setText(clock(minutes));
        long left = Math.max(0L, at - millis) / 1000L;
        ((TextView) prayerHero.findViewById(R.id.hero_countdown)).setText(
                padded(left / 3600) + ":" + padded((left % 3600) / 60) + ":" + padded(left % 60));
    }

    private void startPrayerTicker() {
        stopPrayerTicker();
        prayerTicker = new Runnable() {
            @Override
            public void run() {
                updateCountdown();
                prayerHandler.postDelayed(this, 1000L);
            }
        };
        prayerHandler.postDelayed(prayerTicker, 1000L);
    }

    private void stopPrayerTicker() {
        if (prayerTicker != null) {
            prayerHandler.removeCallbacks(prayerTicker);
            prayerTicker = null;
        }
    }

    /**
     * The pin's tap: asks for a fresh fix and says so on the place line until it lands or the
     * wait runs out. The times and the countdown are recomputed the moment a fix arrives.
     */
    private void refreshPrayerNow() {
        if (prayerRefreshing || prayerHero == null) {
            return;
        }
        prayerRefreshing = true;
        ((TextView) prayerHero.findViewById(R.id.hero_place)).setText("جارٍ تحديث الموقع…");
        prayerHandler.removeCallbacks(prayerRefreshTimeout);
        prayerHandler.postDelayed(prayerRefreshTimeout, 15000L);
        resolvePrayerLocation();
    }

    /**
     * Where the phone is, for the prayer times. A fix already known is used at once, a fresh
     * one is asked for, and the block keeps Cairo's coordinates until either arrives — so the
     * hero is never empty, whether location is slow, off or refused.
     */
    private void resolvePrayerLocation() {
        boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        if (!fine && !coarse) {
            if (!prayerAsked) {
                prayerAsked = true;
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PRAYER_LOCATION);
            }
            return;
        }
        LocationManager manager = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (manager == null) {
            return;
        }
        Location best = null;
        for (String provider : new String[]{LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER}) {
            try {
                Location candidate = manager.getLastKnownLocation(provider);
                if (candidate != null && (best == null || candidate.getTime() > best.getTime())) {
                    best = candidate;
                }
            } catch (SecurityException ignored) {
                // the permission was granted and then taken away: the fallback stays
            } catch (Throwable ignored) {
                // a provider this phone does not have
            }
        }
        if (best != null && System.currentTimeMillis() - best.getTime() < 24L * 3600L * 1000L) {
            applyPrayerLocation(best.getLatitude(), best.getLongitude());
        }
        // LocationListener carries four methods, so it is spelled out rather than a lambda.
        LocationListener listener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                if (location != null) {
                    applyPrayerLocation(location.getLatitude(), location.getLongitude());
                }
            }

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(String provider) {
            }

            @Override
            public void onProviderDisabled(String provider) {
            }
        };
        for (String provider : new String[]{LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER}) {
            try {
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper());
            } catch (Throwable ignored) {
                // no such provider, or no permission left: the known fix or the fallback stands
            }
        }
    }

    private void applyPrayerLocation(double lat, double lng) {
        boolean moved = !prayerHasFix || Math.abs(lat - prayerLat) > 0.002
                || Math.abs(lng - prayerLng) > 0.002;
        boolean wasRefresh = prayerRefreshing;
        prayerLat = lat;
        prayerLng = lng;
        prayerHasFix = true;
        AdhanPrefs.setPlace(this, lat, lng, prayerPlace);
        AdhanScheduler.reschedule(this);
        prayerRefreshing = false;
        prayerHandler.removeCallbacks(prayerRefreshTimeout);
        if (!moved) {
            if (wasRefresh) {
                if (prayerHero != null) {
                    ((TextView) prayerHero.findViewById(R.id.hero_place))
                            .setText(prayerPlace.isEmpty() ? "موقعك الحالي" : prayerPlace);
                }
                toast("المواقيت محدَّثة على موقعك الحالي");
            }
            return;
        }
        refreshPrayerHero();
        describePlace(lat, lng);
        if (wasRefresh) {
            toast("حُدِّث الموقع والمواقيت");
        }
    }

    /** The city under the fix, for the pin line. Silent when the phone has no geocoder. */
    private void describePlace(double lat, double lng) {
        new Thread(() -> {
            String label = "";
            try {
                Geocoder geocoder = new Geocoder(this, new Locale("ar"));
                List<Address> found = geocoder.getFromLocation(lat, lng, 1);
                if (found != null && !found.isEmpty()) {
                    Address address = found.get(0);
                    String city = address.getLocality();
                    if (city == null || city.isEmpty()) {
                        city = address.getSubAdminArea();
                    }
                    if (city == null || city.isEmpty()) {
                        city = address.getAdminArea();
                    }
                    if (city != null && !city.isEmpty()) {
                        label = city;
                    }
                }
            } catch (Throwable ignored) {
                // offline geocoder: the hero says «موقعك الحالي» and the times still compute
            }
            final String place = label;
            if (place.isEmpty()) {
                return;
            }
            runOnUiThread(() -> {
                prayerPlace = place;
                AdhanPrefs.setPlace(this, prayerLat, prayerLng, place);
                if (prayerHero != null) {
                    ((TextView) prayerHero.findViewById(R.id.hero_place)).setText(place);
                }
            });
        }).start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PRAYER_LOCATION) {
            return;
        }
        for (int result : grantResults) {
            if (result == PackageManager.PERMISSION_GRANTED) {
                resolvePrayerLocation();
                return;
            }
        }
        // refused: the hero keeps the fallback coordinates rather than showing nothing
    }

    /** «١١:٥٦ ص», the way the design prints a time. */
    private String clock(int minutesFromMidnight) {
        int hour = (minutesFromMidnight / 60) % 24;
        int minute = minutesFromMidnight % 60;
        int shown = hour % 12;
        if (shown == 0) {
            shown = 12;
        }
        return arabic(shown) + ":" + padded(minute) + (hour < 12 ? " ص" : " م");
    }

    /** «١١:٥٦», the compact form the six-prayer row uses so each one fits its column. */
    private String clockShort(int minutesFromMidnight) {
        int hour = (minutesFromMidnight / 60) % 24;
        int shown = hour % 12;
        if (shown == 0) {
            shown = 12;
        }
        return arabic(shown) + ":" + padded(minutesFromMidnight % 60);
    }

    /** Two digits, Arabic-Indic, for the countdown. */
    private String padded(long value) {
        long v = Math.max(0L, value);
        String digits = v < 10 ? "0" + v : String.valueOf(v);
        StringBuilder out = new StringBuilder(digits.length());
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            out.append(c >= '0' && c <= '9' ? (char) ('\u0660' + (c - '0')) : c);
        }
        return out.toString();
    }

}

/**
 * Row callbacks from the ayah list back into the activity.
 *
 * It lives at the top level, in this same file, because a class cannot
 * implement a type nested inside itself. Everything else stays inside
 * MainActivity.
 */
interface AyahActions {
    void onTafsir(MainActivity.Ayah a);

    void onToggleBookmark(MainActivity.Ayah a, int position);

    void onCopy(MainActivity.Ayah a);

    void onShare(MainActivity.Ayah a);

}

/** Page-level callbacks: an ayah was tapped, or the footer asked for another page. */
interface PageActions {
    void onAyahTapped(int sura, int ayah);

    void onPageNavigate(int page);
}
