package io.freemytv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Home screen picks ("This morning / afternoon / tonight"): what's trending this week plus recent releases, only from
 * the streaming apps installed on the TV (Netflix, Prime Video, Disney+, Max, Apple TV, Hulu, Paramount+, Peacock,
 * Globoplay...), via TMDB (an open movie database that knows what streams where in each country). Three per hour.
 * "Watch" opens the service's app.
 *
 * Each person uses their own free TMDB key (config.properties "tmdb_key", built into the app). It never goes to the log.
 *
 * With a Jellyfin server (config.properties "jellyfin_url", "jellyfin_key", "jellyfin_user"), the picks are instead the
 * latest movies and shows added to it, newest first; OK opens the title's page in the Jellyfin app. TMDB is not used.
 */
final class Recs {
    static final class Pick {
        int id;
        String kind;            // "movie" or "tv"
        String title, backdrop, meta = "", app, pkg;
        String jellyfinId;      // Jellyfin item (movie or series) to open, 32 hex digits without dashes; null = TMDB
        boolean detailed;
    }

    interface Listener { void onRecs(); }

    private static final String API = "https://api.themoviedb.org/3";
    private static final String IMAGES = "https://image.tmdb.org/t/p/original";
    private static final long LIST_EVERY = 6 * 3600_000L;
    /** Bump when what is saved for each title changes (the saved list is discarded and fetched again). */
    private static final int CACHE_VERSION = 4;
    /** Jellyfin: server address (no trailing "/"), its app, and how often the latest additions are fetched again. */
    private static final String JF_URL = Config.JELLYFIN_URL.trim().replaceAll("/+$", "");
    static final String JELLYFIN_PKG = "org.jellyfin.androidtv";
    private static final String JELLYFIN_ACTIVITY = "org.jellyfin.androidtv.ui.startup.StartupActivity";
    private static final long JELLYFIN_EVERY = 30 * 60_000L;
    private static final int JELLYFIN_IMAGE_W = 1920;
    private static final int MANHA = 0, TARDE = 1, NOITE = 2;
    static final String[] PERIOD_LABEL = {"PARA ESTA MANHÃ", "PARA ESTA TARDE", "PARA ESTA NOITE"};
    static final String[] PERIOD_LABEL_RU = {"ЭТИМ УТРОМ", "СЕГОДНЯ ДНЁМ", "СЕГОДНЯ ВЕЧЕРОМ"};
    static final String[] PERIOD_LABEL_EN = {"THIS MORNING", "THIS AFTERNOON", "TONIGHT"};
    static final String[] PERIOD_LABEL_ES = {"PARA ESTA MAÑANA", "PARA ESTA TARDE", "PARA ESTA NOCHE"};
    static final String[] PERIOD_LABEL_DE = {"HEUTE MORGEN", "HEUTE NACHMITTAG", "HEUTE ABEND"};
    static final String[] PERIOD_LABEL_FR = {"CE MATIN", "CET APRÈS-MIDI", "CE SOIR"};
    /** Service name on TMDB (part of the name, lowercase) → TV app (HomeApps key, package). */
    private static final String[][] SERVICES = {
        {"netflix", "netflix", "com.netflix.ninja"},
        {"prime video", "prime", "com.amazon.amazonvideo.livingroom"},
        {"disney", "disney", "com.disney.disneyplus"},
        {"hulu", "hulu", "com.hulu.livingroomplus"},
        {"paramount", "paramount", "com.cbs.ott"},
        {"peacock", "peacock", "com.peacocktv.peacockandroid"},
        {"globoplay", "globoplay", "com.globo.globotv"},
        {"max", "max", "com.wbd.stream"},
        {"apple tv", "appletv", "com.apple.atve.androidtv.appletv"},
    };
    private static final Map<String, String> SERVICE_NAME = new HashMap<>();
    static {
        SERVICE_NAME.put("netflix", "Netflix");
        SERVICE_NAME.put("prime", "Prime Video");
        SERVICE_NAME.put("disney", "Disney+");
        SERVICE_NAME.put("hulu", "Hulu");
        SERVICE_NAME.put("paramount", "Paramount+");
        SERVICE_NAME.put("peacock", "Peacock");
        SERVICE_NAME.put("globoplay", "Globoplay");
        SERVICE_NAME.put("max", "Max");
        SERVICE_NAME.put("appletv", "Apple TV");
        SERVICE_NAME.put("jellyfin", "Jellyfin");
    }
    /** Country for "what streams where" (config.properties "tmdb_region", e.g. US, GB, BR). */
    private static final String REGION = Config.TMDB_REGION.trim().toUpperCase(Locale.ROOT);

    private static Recs instance;

    static synchronized Recs get(Context c) {
        if (instance == null) instance = new Recs(c.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final SharedPreferences cache;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final Map<String, Backdrop> images = new LinkedHashMap<>();   // this hour's, built and ready to draw
    private final java.util.Set<String> pending = new java.util.HashSet<>();
    private volatile List<Pick> picks = new ArrayList<>();
    private volatile int period = -1;
    private volatile long listAt;
    private volatile boolean fetching;
    private volatile String error = "";
    private volatile boolean light;     // light design: builds only the cards (all three tabs' cards fit in memory)
    private volatile long failedAt, keyStamp;
    private volatile String listLanguage = "";   // language used for the saved titles, genres and texts

    private Recs(Context c) {
        context = c;
        cache = c.getSharedPreferences("recs", Context.MODE_PRIVATE);
        if (cache.getInt("version", 0) != CACHE_VERSION) cache.edit().clear().putInt("version", CACHE_VERSION).apply();
        try {
            String saved = cache.getString("picks", null);
            if (saved != null) picks = parse(new JSONArray(saved));
            period = cache.getInt("period", -1);
            listAt = cache.getLong("listAt", 0);
            listLanguage = cache.getString("language", cache.getBoolean("english", false) ? "en" : "pt");
            keyStamp = cache.getLong("keyStamp", 0);
        } catch (Exception ignored) {
        }
    }

    void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    void removeListener(Listener l) { listeners.remove(l); }

    static boolean hasKey(Context c) {
        return !Config.TMDB_KEY.trim().isEmpty() || jellyfin();
    }

    /** A Jellyfin server is set up: the picks are its latest additions instead of TMDB's. */
    static boolean jellyfin() {
        if (JF_URL.isEmpty()) return false;
        // accounts signed in with Quick Connect; or the older admin key + user in config.properties. Neither: TMDB.
        return !JellyfinAccounts.list().isEmpty() || (!Config.JELLYFIN_KEY.trim().isEmpty() && !Config.JELLYFIN_USER.trim().isEmpty());
    }

    /** The token for the banner's requests: the first signed-in account's, else the admin key. */
    private static String jellyfinToken() {
        List<JellyfinAccounts.Account> a = JellyfinAccounts.list();
        return a.isEmpty() ? Config.JELLYFIN_KEY.trim() : a.get(0).token;
    }

    private static String jellyfinUser() {
        List<JellyfinAccounts.Account> a = JellyfinAccounts.list();
        return a.isEmpty() ? Config.JELLYFIN_USER.trim() : a.get(0).id;
    }

    /** The pick comes from the source in use (a saved list from the other source is ignored until it's replaced). */
    private static boolean current(Pick p) {
        return jellyfin() == (p.jellyfinId != null);
    }

    /** Last fetch, for the settings screen: {count, error, at}. Written by the home screen (another process). */
    static JSONObject status(Context c) {
        File f = new File(c.getFilesDir(), "recs-status.json");
        if (!f.exists() || !hasKey(c)) return new JSONObject();
        try (FileInputStream in = new FileInputStream(f)) {
            return new JSONObject(read(in));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void writeStatus() {
        try (FileOutputStream out = new FileOutputStream(new File(context.getFilesDir(), "recs-status.json"))) {
            out.write(new JSONObject().put("count", picks.size()).put("error", error).put("at", System.currentTimeMillis())
                    .toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    String error() { return error; }

    static String periodLabel() {
        if (jellyfin()) return JellyfinAccounts.list().isEmpty() ? Ui.tr("ADICIONADOS RECENTEMENTE", "RECENTLY ADDED")
                : Ui.tr("ASSISTINDO E NOVIDADES", "WATCHING AND NEW");
        return (Ui.ru ? PERIOD_LABEL_RU : Ui.es ? PERIOD_LABEL_ES : Ui.de ? PERIOD_LABEL_DE : Ui.fr ? PERIOD_LABEL_FR : Ui.en ? PERIOD_LABEL_EN : PERIOD_LABEL)
                [period(System.currentTimeMillis())];
    }

    private static int period(long now) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        return hour >= 5 && hour < 12 ? MANHA : hour >= 12 && hour < 18 ? TARDE : NOITE;
    }

    /** This hour's picks (the first is the featured one; the arrows switch to the others). */
    List<Pick> now() {
        return now(null);
    }

    /** This hour's 3, movies only ("movie") or shows only ("tv"); null = both (the home screen tabs). */
    List<Pick> now(String kind) {
        List<Pick> list = new ArrayList<>();
        if (!hasKey(context)) return list;    // no TMDB key: no recommendations
        Map<String, Boolean> have = new HashMap<>();   // one look per app, not per title (this runs every 15 s)
        for (Pick p : picks) {
            if ((kind == null || kind.equals(p.kind)) && current(p)
                    && (!p.detailed || (p.pkg != null && have.computeIfAbsent(p.pkg, this::installed)))) list.add(p);   // app missing: skip
        }
        if (list.isEmpty()) return list;
        // Jellyfin: the newest additions first (the list is in the server's order, newest first), no rotation.
        boolean newest = jellyfin();
        long hour = System.currentTimeMillis() / 3600_000L;
        // Three per hour, never two from the same franchise ("Law & Order" and "Law & Order: Special…").
        List<Pick> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < list.size() && out.size() < 3; i++) {
            Pick p = list.get(newest ? i : (int) ((hour * 3 + i) % list.size()));
            if (seen.add(franchise(p.title))) out.add(p);
        }
        return out;
    }

    /** "Law & Order: Special Victims Unit" → "law & order" (what comes before ":" or " - "). */
    private static String franchise(String title) {
        String t = title == null ? "" : title.toLowerCase(Locale.ROOT);
        int cut = t.indexOf(':');
        if (cut < 0) cut = t.indexOf(" - ");
        return (cut > 0 ? t.substring(0, cut) : t).trim();
    }

    /** Name of the service the pick is on ("Netflix"), or empty. */
    static String serviceName(Pick p) {
        return p == null || p.app == null ? "" : SERVICE_NAME.get(p.app);
    }

    /** The pick's ready backdrop (or null: builds it in the background and notifies when it's ready). */
    Backdrop backdrop(Pick p) {
        if (p == null || p.backdrop == null) return null;
        final String key = p.backdrop;    // the details may swap the image midway
        synchronized (images) {
            Backdrop b = images.get(key);
            if (b != null) return b;
            if (!pending.add(key)) return null;
        }
        io.execute(() -> {
            try {
                loadImage(p);
            } finally {
                synchronized (images) { pending.remove(key); }
            }
        });
        return null;
    }

    private boolean hasImage(Pick p) {
        return p.backdrop != null && imageFile(p).exists();
    }

    private File imageFile(Pick p) {
        return new File(new File(context.getCacheDir(), "recs"), p.backdrop.replace("/", ""));
    }

    /** With a key: fetches the list if stale or the time of day (morning/afternoon/night) changed; then the details. */
    void refreshIfStale() {
        if (!hasKey(context) || fetching) return;
        long now = System.currentTimeMillis();
        long stamp = sourceStamp();   // a new key, country or installed streaming-app set refetches
        boolean newKey = stamp != keyStamp;
        long sinceFail = now - failedAt;    // negative = the clock went back: don't wait
        if (!newKey && failedAt != 0 && sinceFail >= 0 && sinceFail < 10 * 60_000L) return;
        int p = period(now);
        boolean jf = jellyfin();    // Jellyfin: every 30 min at most, whatever the time of day
        boolean stale = newKey || (jf ? now - listAt > JELLYFIN_EVERY : p != period || now - listAt > LIST_EVERY)
                || now < listAt || picks.isEmpty() || !listLanguage.equals(Ui.language);
        boolean missing = false;
        for (Pick pick : wanted()) missing |= !pick.detailed || !hasImage(pick);
        if (!stale && !missing) return;
        keyStamp = stamp;
        fetching = true;
        io.execute(() -> {
            try {
                if (stale && jf) fetchJellyfin(p);
                else if (stale) fetchList(p);
                // One failing title doesn't stop the others; whatever has no app on the TV is not downloaded.
                int failures = 0, tried = 0;
                String last = "";
                for (Pick pick : wanted()) {
                    tried++;
                    try {
                        if (!pick.detailed) fetchDetails(pick);
                        if (pick.pkg != null) download(pick);
                    } catch (Exception e) {
                        failures++;
                        last = e.getMessage() == null ? e.toString() : e.getMessage();
                    }
                }
                save();
                if (tried > 0 && failures == tried) throw new IOException(last);
                error = "";
                failedAt = 0;
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
                failedAt = System.currentTimeMillis();
                AppLog.w("recommendations: " + error);
            } finally {
                fetching = false;
                writeStatus();
                notifyListeners();
            }
        });
    }

    /** Home screen design: the ready images are rebuilt for it (the light design uses cards, not the whole photo). */
    void setLight(boolean value) {
        if (value == light) return;
        light = value;
        synchronized (images) {
            images.clear();
        }
    }

    /**
     * Screensaver: the picks with an app on the TV and an image already on disk, starting with this hour's (the
     * featured one first), never two from the same franchise.
     */
    List<Pick> showcase() {
        List<Pick> out = new ArrayList<>();
        if (!hasKey(context)) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Pick p : wanted()) if (hasImage(p) && seen.add(franchise(p.title))) out.add(p);
        Map<String, Boolean> have = new HashMap<>();
        for (Pick p : picks) {
            if (p.detailed && p.pkg != null && current(p) && have.computeIfAbsent(p.pkg, this::installed) && hasImage(p)
                    && seen.add(franchise(p.title))) out.add(p);
        }
        return out;
    }

    /** The pick's original image if it's already on disk (the screensaver loads it in its own way), or null. */
    File readyImage(Pick p) {
        return hasImage(p) ? imageFile(p) : null;
    }

    /**
     * While the screensaver is showing: details and image for every pick in the list (not just this hour's), one at a
     * time in the background, so it has more photos. Not used otherwise.
     */
    void prefetchAll() {
        if (!hasKey(context) || fetching) return;
        long sinceFail = System.currentTimeMillis() - failedAt;
        if (failedAt != 0 && sinceFail >= 0 && sinceFail < 10 * 60_000L) return;
        List<Pick> todo = new ArrayList<>();
        for (Pick p : picks) if (current(p) && (!p.detailed || (p.pkg != null && !hasImage(p)))) todo.add(p);
        if (todo.isEmpty()) return;
        fetching = true;
        io.execute(() -> {
            int failures = 0;
            String last = "";
            try {
                // One failing title (gone from TMDB, an image that won't download) doesn't stop the others.
                for (Pick p : todo) {
                    try {
                        if (!p.detailed) fetchDetails(p);
                        if (p.pkg != null) download(p);
                    } catch (Exception e) {
                        failures++;
                        last = e.getMessage() == null ? e.toString() : e.getMessage();
                    }
                }
                save();
                if (failures == todo.size()) {
                    error = last;
                    failedAt = System.currentTimeMillis();
                    AppLog.w("recommendations (screensaver): " + last);
                }
            } finally {
                fetching = false;
                notifyListeners();
            }
        });
    }

    /** This hour's picks for the three tabs (Explore, Movies, Shows), without repeats. */
    List<Pick> wanted() {
        List<Pick> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String kind : new String[] {null, "movie", "tv"}) {
            for (Pick p : now(kind)) if (seen.add(key(p))) out.add(p);
        }
        return out;
    }

    /** Movies and shows are numbered separately on TMDB: a pick is identified by type + number (Jellyfin: its item). */
    static String key(Pick p) {
        return p.jellyfinId != null ? "jellyfin:" + p.jellyfinId : p.kind + ":" + p.id;
    }

    /**
     * What OK on a pick opens: the service's app, or for Jellyfin the title's page in its app (explicit start with the
     * item's id; CLEAR_TASK so a Jellyfin already open in the background shows this title, not where it was left).
     */
    static HomeApps.Item appItem(Pick p) {
        HomeApps.Item it = HomeApps.app(p.pkg, serviceName(p));
        if (p.jellyfinId != null) {
            it.intent = new Intent()
                    .setComponent(new ComponentName(JELLYFIN_PKG, JELLYFIN_ACTIVITY))
                    .putExtra("ItemId", uuid(p.jellyfinId))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        }
        return it;
    }

    /** "906c6f41125886b3b0f2fc9d5708df3b" → "906c6f41-1258-86b3-b0f2-fc9d5708df3b" (the app wants the dashed form). */
    static String uuid(String id) {
        String h = id.replace("-", "");
        if (h.length() != 32) return id;
        return h.substring(0, 8) + "-" + h.substring(8, 12) + "-" + h.substring(12, 16) + "-" + h.substring(16, 20)
                + "-" + h.substring(20);
    }

    private void notifyListeners() {
        main.post(() -> { for (Listener l : new ArrayList<>(listeners)) l.onRecs(); });
    }

    // MARK: - TMDB

    private void fetchList(int p) throws Exception {
        // The services the TV has, by their TMDB ids in your region.
        Map<Integer, String[]> services = new HashMap<>();
        JSONArray providers = get("/watch/providers/movie?language=" + lang() + "&watch_region=" + REGION).getJSONArray("results");
        for (int i = 0; i < providers.length(); i++) {
            JSONObject o = providers.getJSONObject(i);
            String[] s = service(o.optString("provider_name"));
            if (s != null && installed(s[2])) services.put(o.getInt("provider_id"), s);
        }
        if (services.isEmpty()) throw new IOException("none of the TV's streaming services are on TMDB");
        StringBuilder ids = new StringBuilder();
        for (int id : services.keySet()) ids.append(ids.length() == 0 ? "" : "|").append(id);
        String common = "&language=" + lang() + "&watch_region=" + REGION + "&with_watch_monetization_types=flatrate&include_adult=false"
                + "&sort_by=popularity.desc&with_watch_providers=" + URLEncoder.encode(ids.toString(), "UTF-8");
        // 1. Trending this week (TMDB goes by what people are watching and searching for right now), only what is
        //    on one of the TV's services: the details say where (and are then ready).
        List<Pick> hotMovies = new ArrayList<>(), hotShows = new ArrayList<>();
        for (String kind : new String[] {"movie", "tv"}) {
            JSONArray hot = get("/trending/" + kind + "/week?language=" + lang()).getJSONArray("results");
            List<Pick> candidates = new ArrayList<>();
            for (int i = 0; i < hot.length() && i < 20; i++) add(candidates, hot.getJSONObject(i), kind);
            for (Pick pick : candidates) {
                try {
                    fetchDetails(pick);
                } catch (Exception e) {
                    continue;
                }
                if (pick.pkg != null) (kind.equals("movie") ? hotMovies : hotShows).add(pick);
            }
        }
        // 2. Recent releases on the TV's services: movies from the past year and shows with a new episode in the
        //    past 3 months.
        JSONArray movies = get("/discover/movie?vote_count.gte=30&primary_release_date.gte=" + day(-365)
                + "&primary_release_date.lte=" + day(0) + common).getJSONArray("results");
        JSONArray shows = get("/discover/tv?vote_count.gte=20&air_date.gte=" + day(-90) + "&air_date.lte=" + day(0)
                + common).getJSONArray("results");
        List<Pick> newMovies = new ArrayList<>(), newShows = new ArrayList<>();
        for (int i = 0; i < movies.length(); i++) add(newMovies, movies.getJSONObject(i), "movie");
        for (int i = 0; i < shows.length(); i++) add(newShows, shows.getJSONObject(i), "tv");
        // Trending first, then the new releases; movies and shows alternating, without repeats, up to 24.
        List<Pick> list = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        alternate(list, seen, hotMovies, hotShows, 24);
        alternate(list, seen, newMovies, newShows, 24);
        if (list.isEmpty()) throw new IOException("TMDB returned no recommendations");
        picks = list;
        period = p;
        listAt = System.currentTimeMillis();
        listLanguage = Ui.language;
    }

    /** Language of titles and genres; the services come from the region. */
    private static String lang() {
        if (Ui.ru) return "ru-RU";
        if (Ui.es) return "ES".equals(java.util.Locale.getDefault().getCountry()) ? "es-ES" : "es-MX";
        if (Ui.de) return "de-DE";   // TMDB's de-AT and de-CH have few translations of their own
        if (Ui.fr) return "fr-FR";
        return Ui.en ? "en-US" : "pt-BR";
    }

    private static void alternate(List<Pick> out, java.util.Set<String> seen, List<Pick> a, List<Pick> b, int max) {
        for (int i = 0; i < Math.max(a.size(), b.size()) && out.size() < max; i++) {
            if (i < a.size() && seen.add(key(a.get(i)))) out.add(a.get(i));
            if (i < b.size() && out.size() < max && seen.add(key(b.get(i)))) out.add(b.get(i));
        }
    }

    /** The date `offset` days from today, as "2026-10-19" (negative = in the past). */
    private static String day(int offset) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, offset);
        return String.format(Locale.US, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    private static void add(List<Pick> list, JSONObject o, String kind) {
        String backdrop = o.optString("backdrop_path", "");
        if (backdrop.isEmpty() || "null".equals(backdrop)) return;
        Pick p = new Pick();
        p.id = o.optInt("id");
        p.kind = kind;
        p.title = o.optString(kind.equals("movie") ? "title" : "name");
        p.backdrop = backdrop;
        list.add(p);
    }

    /** Genre, runtime (or seasons) and the service it's on, among the ones the TV has. */
    private void fetchDetails(Pick p) throws Exception {
        JSONObject o = get("/" + p.kind + "/" + p.id
                + "?language=" + lang() + "&append_to_response=watch/providers,images&include_image_language=null," + Ui.language + ",en");
        p.title = title(p, o);
        String best = bestBackdrop(o.optJSONObject("images"));
        if (best != null) p.backdrop = best;
        List<String> parts = new ArrayList<>();
        JSONArray genres = o.optJSONArray("genres");
        if (p.kind.equals("tv")) parts.add(Ui.tr("Série", "Series"));
        if (genres != null && genres.length() > 0) {
            String name = genres.getJSONObject(0).optString("name");
            parts.add(Ui.en ? name : genre(name));
        }
        if (p.kind.equals("movie")) addRuntime(parts, o.optInt("runtime"));
        else addSeasons(parts, o.optInt("number_of_seasons"));
        JSONObject wp = o.optJSONObject("watch/providers");
        JSONObject br = wp == null ? null : wp.optJSONObject("results") == null ? null : wp.optJSONObject("results").optJSONObject(REGION);
        JSONArray flat = br == null ? null : br.optJSONArray("flatrate");
        for (int i = 0; flat != null && i < flat.length() && p.app == null; i++) {
            String[] s = service(flat.getJSONObject(i).optString("provider_name"));
            if (s != null && installed(s[2])) {
                p.app = s[1];
                p.pkg = s[2];
            }
        }
        if (p.app != null) parts.add(SERVICE_NAME.get(p.app));
        p.meta = String.join(" · ", parts);
        p.detailed = true;
    }

    /** A movie's runtime, "1 h 45 min" (nothing if unknown). */
    private static void addRuntime(List<String> parts, int minutes) {
        if (minutes > 0 && Ui.ru) parts.add(minutes >= 60 ? (minutes / 60) + " ч " + (minutes % 60) + " мин" : minutes + " мин");
        else if (minutes > 0 && Ui.en) parts.add(minutes >= 60 ? (minutes / 60) + "h " + (minutes % 60) + "m" : minutes + "m");
        else if (minutes > 0) parts.add(minutes >= 60 ? (minutes / 60) + " h " + (minutes % 60) + " min" : minutes + " min");
    }

    /** A show's number of seasons, "3 saisons" (nothing if unknown). */
    private static void addSeasons(List<String> parts, int seasons) {
        if (seasons > 0 && Ui.ru) parts.add(Russian.count(seasons, "сезон", "сезона", "сезонов"));
        else if (seasons > 0 && Ui.en) parts.add(seasons == 1 ? "1 season" : seasons + " seasons");
        else if (seasons > 0 && Ui.de) parts.add(seasons == 1 ? "1 Staffel" : seasons + " Staffeln");
        else if (seasons > 0 && Ui.fr) parts.add(seasons == 1 ? "1 saison" : seasons + " saisons");
        else if (seasons > 0) parts.add(seasons == 1 ? "1 temporada" : seasons + " temporadas");
    }

    /**
     * Without a title in the TV's language TMDB answers with the original one, so a Korean series on a German TV reads
     * "닥터X: 하얀 마피아의 시대". Then the English title, when TMDB has one (one more request, only for those).
     */
    private String title(Pick p, JSONObject o) {
        String field = p.kind.equals("movie") ? "title" : "name";
        String own = o.optString(field, p.title);
        String original = o.optString("original_language");
        if (Ui.en || own.isEmpty() || !own.equals(o.optString("original_" + field))
                || Ui.language.equals(original) || "en".equals(original)) return own;
        try {
            String english = get("/" + p.kind + "/" + p.id + "?language=en-US").optString(field);
            return english.isEmpty() ? own : english;
        } catch (Exception e) {
            return own;
        }
    }

    /** TV genres that TMDB returns in English even in pt-BR. */
    private static final String[][] GENRES_PT = {
        {"Action & Adventure", "Ação e Aventura"}, {"Sci-Fi & Fantasy", "Ficção Científica e Fantasia"},
        {"War & Politics", "Guerra e Política"}, {"Kids", "Infantil"}, {"News", "Notícias"}, {"Soap", "Novela"},
        {"Talk", "Entrevistas"},
    };
    private static final String[][] GENRES_ES = {
        {"Action & Adventure", "Acción y Aventura"}, {"Sci-Fi & Fantasy", "Ciencia ficción y Fantasía"},
        {"War & Politics", "Guerra y Política"}, {"Kids", "Infantil"}, {"News", "Noticias"},
        {"Soap", "Telenovela"}, {"Talk", "Entrevistas"},
    };
    private static final String[][] GENRES_DE = {
        {"Action & Adventure", "Action & Abenteuer"}, {"War & Politics", "Krieg & Politik"}, {"Kids", "Kinder"},
        {"News", "Nachrichten"}, {"Soap", "Seifenoper"}, {"Talk", "Talkshow"},
    };
    private static final String[][] GENRES_FR = {
        {"Action & Adventure", "Action & Aventure"}, {"Sci-Fi & Fantasy", "Science-fiction & Fantastique"},
        {"War & Politics", "Guerre & Politique"}, {"Kids", "Enfants"}, {"News", "Actualités"},
        {"Soap", "Feuilleton"}, {"Talk", "Talk-show"},
        // Jellyfin keeps its series' genres as its metadata gave them, often in English
        {"Drama", "Drame"}, {"Comedy", "Comédie"}, {"Science Fiction", "Science-fiction"}, {"Fantasy", "Fantastique"},
        {"Adventure", "Aventure"}, {"Mystery", "Mystère"}, {"Horror", "Horreur"}, {"History", "Histoire"},
        {"War", "Guerre"}, {"Family", "Familial"}, {"Documentary", "Documentaire"}, {"Music", "Musique"},
        {"Musical", "Comédie musicale"}, {"Children", "Enfants"}, {"Reality", "Téléréalité"},
    };

    private static String genre(String name) {
        if (Ui.ru) return Russian.text(name);
        for (String[] g : Ui.es ? GENRES_ES : Ui.de ? GENRES_DE : Ui.fr ? GENRES_FR : GENRES_PT) if (g[0].equalsIgnoreCase(name)) return g[1];
        return name;
    }

    /**
     * The title's best backdrop: no text written over it (our own text goes on top of it), the closest to 1920 wide
     * (larger only costs download, disk and decoding) and, on a tie, the highest rated.
     */
    private static String bestBackdrop(JSONObject images) {
        JSONArray list = images == null ? null : images.optJSONArray("backdrops");
        String best = null;
        double bestScore = -1;
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject b = list.optJSONObject(i);
            if (b == null || b.optString("file_path", "").isEmpty()) continue;
            boolean textless = b.isNull("iso_639_1");
            int width = b.optInt("width");
            double score = (textless ? 1e7 : 0) + Math.min(width, 1920) * 100 - Math.max(0, width - 1920) + b.optDouble("vote_average", 0);
            if (score > bestScore) {
                bestScore = score;
                best = b.optString("file_path");
            }
        }
        return best;
    }

    private static String[] service(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String[] s : SERVICES) {
            if (s[0].equals("max") ? n.matches(".*\\bmax\\b.*") : n.contains(s[0])) return s;
        }
        return null;
    }

    private boolean installed(String pkg) {
        return HomeApps.launchIntent(context.getPackageManager(), pkg) != null;
    }

    private long sourceStamp() {
        long stamp = Config.TMDB_KEY.hashCode() * 31L + REGION.hashCode();
        for (String[] service : SERVICES) stamp = stamp * 31L + (installed(service[2]) ? service[2].hashCode() : 0);
        if (jellyfin()) {   // another server, user or key, or the Jellyfin app (un)installed: fetch again
            stamp = stamp * 31L + (JF_URL + "\n" + Config.JELLYFIN_USER.trim() + "\n" + JellyfinAccounts.stamp() + "\n" + Config.JELLYFIN_KEY.trim()).hashCode();
            stamp = stamp * 31L + (installed(JELLYFIN_PKG) ? 1 : 2);
        }
        return stamp;
    }

    private JSONObject get(String path) throws IOException, org.json.JSONException {
        String key = readKey();
        if (key == null) throw new IOException("no TMDB key");
        boolean bearer = key.startsWith("eyJ");   // read access token (v4) or API key (v3)
        String url = API + path + (bearer ? "" : (path.contains("?") ? "&" : "?") + "api_key=" + URLEncoder.encode(key, "UTF-8"));
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("Accept", "application/json");
        if (bearer) c.setRequestProperty("Authorization", "Bearer " + key);
        try {
            int code = c.getResponseCode();
            if (code == 401) throw new IOException("TMDB rejected the key");
            if (code != 200) throw new IOException("TMDB returned HTTP " + code);
            return new JSONObject(read(c.getInputStream()));
        } finally {
            c.disconnect();
        }
    }

    private String readKey() {
        String key = Config.TMDB_KEY.trim();
        return key.isEmpty() ? null : key;
    }

    // MARK: - Jellyfin

    /**
     * The latest movies and shows added to the Jellyfin server, newest first (the server's order). An episode stands
     * for its series (its title, photo, genres and seasons), once per series. Up to 24, like TMDB's list.
     */
    private void fetchJellyfin(int p) throws Exception {
        String user = URLEncoder.encode(jellyfinUser(), "UTF-8");
        String fields = "&Fields=Overview,Genres,ProductionYear,RunTimeTicks,ParentBackdropItemId,ChildCount"
                + "&EnableImageTypes=Backdrop,Logo,Primary,Thumb";
        JSONArray latest = new JSONArray();
        // jellyfin_users (names, comma-separated): first what those accounts are watching (Resume: started, most
        // recent first; then NextUp: the next episode of their shows), then the latest additions to fill the list.
        if (!JellyfinAccounts.list().isEmpty()) {
            try {
                for (JSONObject o : watching(fields)) latest.put(o);
            } catch (Exception e) {
                AppLog.w("recommendations: Jellyfin watching: " + e.getMessage());   // the latest additions still show
            }
        }
        JSONArray added = new JSONArray(jellyfinGet("/Users/" + user + "/Items/Latest?Limit=30"
                + "&IncludeItemTypes=Movie,Episode,Series&GroupItems=true" + fields));
        for (int i = 0; i < added.length(); i++) latest.put(added.opt(i));
        // The series themselves, in one request: genres, first year and seasons (an episode doesn't have them, and in
        // this list a series' ChildCount counts its new episodes, not its seasons).
        java.util.Set<String> seriesIds = new java.util.LinkedHashSet<>();
        for (int i = 0; i < latest.length(); i++) {
            JSONObject o = latest.optJSONObject(i);
            if (o == null) continue;
            String type = o.optString("Type");
            String id = type.equals("Series") ? o.optString("Id") : type.equals("Episode") ? o.optString("SeriesId") : "";
            if (!id.isEmpty()) seriesIds.add(id);
        }
        Map<String, JSONObject> series = new HashMap<>();
        if (!seriesIds.isEmpty()) {
            try {
                JSONArray found = new JSONObject(jellyfinGet("/Users/" + user + "/Items?Ids=" + String.join(",", seriesIds)
                        + "&Fields=Genres,ProductionYear,ChildCount&EnableImageTypes=Backdrop,Primary,Thumb"))
                        .optJSONArray("Items");
                for (int i = 0; found != null && i < found.length(); i++) {
                    JSONObject s = found.optJSONObject(i);
                    if (s != null) series.put(s.optString("Id"), s);
                }
            } catch (Exception e) {
                AppLog.w("recommendations: Jellyfin series details: " + e.getMessage());   // the list still shows
            }
        }
        List<Pick> list = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < latest.length() && list.size() < 24; i++) {
            JSONObject o = latest.optJSONObject(i);
            if (o == null) continue;
            String type = o.optString("Type");
            String id, title;
            JSONObject info;    // where the genres, year and images come from (null = unknown)
            boolean movie = type.equals("Movie");
            if (movie) {
                id = o.optString("Id");
                title = o.optString("Name");
                info = o;
            } else if (type.equals("Series")) {
                id = o.optString("Id");
                title = o.optString("Name");
                info = series.containsKey(id) ? series.get(id) : o;
            } else if (type.equals("Episode")) {
                id = o.optString("SeriesId");
                title = o.optString("SeriesName");
                info = series.get(id);
            } else {
                continue;
            }
            if (id.isEmpty() || title.isEmpty() || !seen.add(id)) continue;
            String image = info == null ? null : jellyfinImage(info);
            if (image == null && !o.optString("ParentBackdropItemId").isEmpty()) {
                image = jellyfinImageKey(o.optString("ParentBackdropItemId"), "Backdrop", "");   // the series' photo
            }
            if (image == null) continue;    // nothing to show on the card
            Pick pick = new Pick();
            pick.jellyfinId = id.replace("-", "").toLowerCase(Locale.ROOT);
            pick.id = pick.jellyfinId.hashCode();
            pick.kind = movie ? "movie" : "tv";
            pick.title = title;
            pick.backdrop = image;
            List<String> parts = new ArrayList<>();
            int year = info == null ? 0 : info.optInt("ProductionYear");
            if (year > 0) parts.add(String.valueOf(year));
            JSONArray genres = info == null ? null : info.optJSONArray("Genres");
            String genre = genres == null ? "" : genres.optString(0, "");
            if (!genre.isEmpty()) parts.add(Ui.en ? genre : genre(genre));
            if (movie) addRuntime(parts, (int) Math.round(o.optLong("RunTimeTicks") / 600_000_000.0));   // 1 tick = 100 ns
            else if (series.containsKey(id)) addSeasons(parts, series.get(id).optInt("ChildCount"));
            pick.meta = String.join(" · ", parts);
            pick.app = "jellyfin";
            pick.pkg = JELLYFIN_PKG;
            pick.detailed = true;
            list.add(pick);
        }
        if (list.isEmpty()) throw new IOException("Jellyfin returned no titles");
        picks = list;
        period = p;
        listAt = System.currentTimeMillis();
        listLanguage = Ui.language;
    }

    /**
     * What the jellyfin_users accounts are watching: their Resume items, most recently played first (all accounts
     * together), then their NextUp episodes, one account after the other.
     */
    private List<JSONObject> watching(String fields) throws Exception {
        List<JSONObject> resume = new ArrayList<>(), next = new ArrayList<>();
        for (JellyfinAccounts.Account a : JellyfinAccounts.list()) {
            String u = URLEncoder.encode(a.id, "UTF-8");
            try {
                JSONArray r = new JSONObject(jellyfinGet("/Users/" + u + "/Items/Resume?Limit=12&MediaTypes=Video"
                        + "&IncludeItemTypes=Movie,Episode" + fields, a.token)).optJSONArray("Items");
                for (int i = 0; r != null && i < r.length(); i++) if (r.optJSONObject(i) != null) resume.add(r.optJSONObject(i));
                JSONArray n = new JSONObject(jellyfinGet("/Shows/NextUp?UserId=" + u + "&Limit=12" + fields, a.token))
                        .optJSONArray("Items");
                for (int i = 0; n != null && i < n.length(); i++) if (n.optJSONObject(i) != null) next.add(n.optJSONObject(i));
            } catch (IOException e) {
                AppLog.w("recommendations: Jellyfin account " + a.name + ": " + e.getMessage());   // the others still count
            }
        }
        java.util.Collections.sort(resume, (x, y) -> lastPlayed(y).compareTo(lastPlayed(x)));
        resume.addAll(next);
        return resume;
    }

    /** When the item was last played (ISO 8601, so it sorts as text); "" if never. */
    private static String lastPlayed(JSONObject o) {
        JSONObject d = o.optJSONObject("UserData");
        return d == null ? "" : d.optString("LastPlayedDate", "");
    }

    /** The item's wide photo: its backdrop, otherwise its thumbnail, otherwise its poster; null if it has none. */
    private static String jellyfinImage(JSONObject o) {
        String id = o.optString("Id");
        if (id.isEmpty()) return null;
        JSONArray backdrops = o.optJSONArray("BackdropImageTags");
        if (backdrops != null && backdrops.length() > 0) return jellyfinImageKey(id, "Backdrop", backdrops.optString(0));
        JSONObject tags = o.optJSONObject("ImageTags");
        for (String type : new String[] {"Thumb", "Primary"}) {
            if (tags != null && tags.has(type)) return jellyfinImageKey(id, type, tags.optString(type));
        }
        return null;
    }

    /**
     * The image as Pick.backdrop: "jellyfin-<item>-<type>-<tag>". Letters and digits only between the dashes, so it is
     * also a valid file name in the cache (and a new tag, a new image on the server, means a new file).
     */
    private static String jellyfinImageKey(String item, String type, String tag) {
        String t = tag == null ? "" : tag.replaceAll("[^A-Za-z0-9]", "");
        return "jellyfin-" + item.replaceAll("[^A-Za-z0-9]", "") + "-" + type + "-" + (t.isEmpty() ? "0" : t);
    }

    private static boolean isJellyfinImage(Pick p) {
        return p.backdrop != null && p.backdrop.startsWith("jellyfin-");
    }

    /** Where to download a "jellyfin-…" image (the key goes in the header, not the address). */
    private static String jellyfinImageUrl(Pick p) throws IOException {
        String[] part = p.backdrop.split("-");
        if (part.length != 4) throw new IOException("unreadable image");
        return JF_URL + "/Items/" + part[1] + "/Images/" + part[2] + "?maxWidth=" + JELLYFIN_IMAGE_W + "&quality=85"
                + (part[3].equals("0") ? "" : "&tag=" + part[3]);
    }

    private static void authorize(HttpURLConnection c) {
        authorize(c, jellyfinToken());
    }

    private static void authorize(HttpURLConnection c, String token) {
        c.setRequestProperty("Authorization", "MediaBrowser Token=\"" + token + "\"");
    }

    private static String jellyfinGet(String path) throws IOException {
        return jellyfinGet(path, jellyfinToken());
    }

    private static String jellyfinGet(String path, String token) throws IOException {
        if (token.isEmpty()) throw new IOException("no Jellyfin account");
        HttpURLConnection c = (HttpURLConnection) new URL(JF_URL + path).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Accept", "application/json");
        authorize(c, token);
        try {
            int code = c.getResponseCode();
            if (code == 401 || code == 403) throw new IOException("Jellyfin rejected the key");
            if (code != 200) throw new IOException("Jellyfin returned HTTP " + code);
            return read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    // MARK: - Images (TMDB originals on disk, up to 24 so the whole list fits; this hour's kept ready in memory)

    private void download(Pick p) throws IOException {
        File f = imageFile(p);
        if (f.exists()) return;
        //noinspection ResultOfMethodCallIgnored
        f.getParentFile().mkdirs();
        File part = new File(f.getPath() + ".part");
        boolean jf = isJellyfinImage(p);
        HttpURLConnection c = (HttpURLConnection) new URL(jf ? jellyfinImageUrl(p) : IMAGES + p.backdrop).openConnection();
        if (jf) authorize(c);
        c.setConnectTimeout(8000);
        c.setReadTimeout(20000);
        try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        } finally {
            c.disconnect();
        }
        if (!part.renameTo(f)) throw new IOException("couldn't save the image");
        prune(f.getParentFile());
    }

    /** Reads the original (≥ 1920 wide) and builds the backdrop (Backdrop: cards plus frosted and glass versions). */
    private void loadImage(Pick p) {
        synchronized (images) {
            if (images.containsKey(p.backdrop)) return;
        }
        File f = imageFile(p);
        try {
            download(p);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), bounds);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 1;
            while (bounds.outWidth / (opts.inSampleSize * 2) >= Backdrop.W) opts.inSampleSize *= 2;
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), opts);
            if (b == null) throw new IOException("unreadable image");
            AppLog.w("backdrop \u201c" + p.title + "\u201d: " + bounds.outWidth + "×" + bounds.outHeight);
            boolean forLight = light;
            Backdrop backdrop = Backdrop.make(b, forLight);
            if (forLight != light) return;   // the design changed midway: this one is stale
            synchronized (images) {
                images.put(p.backdrop, backdrop);
                while (images.size() > (forLight ? 10 : 4)) images.remove(images.keySet().iterator().next());
            }
            notifyListeners();
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            AppLog.w("recommendation image: " + e.getMessage());
        }
    }

    void trim() {
        // Explore's picks stay: the home screen opens on that tab, so its cards are never gray when you come back.
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (Pick p : now(null)) if (p.backdrop != null) keep.add(p.backdrop);
        synchronized (images) {
            images.keySet().retainAll(keep);
        }
    }

    private static void prune(File dir) {
        // A download cut off when the system stopped the app leaves its .part behind.
        long stale = System.currentTimeMillis() - 10 * 60_000L;
        File[] parts = dir.listFiles((d, name) -> name.endsWith(".part"));
        for (int i = 0; parts != null && i < parts.length; i++) {
            //noinspection ResultOfMethodCallIgnored
            if (parts[i].lastModified() < stale) parts[i].delete();
        }
        File[] files = dir.listFiles((d, name) -> !name.endsWith(".part"));
        if (files == null || files.length <= 24) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < files.length - 24; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    // MARK: - List cache

    private void save() {
        try {
            JSONArray a = new JSONArray();
            for (Pick p : picks) {
                a.put(new JSONObject().put("id", p.id).put("kind", p.kind).put("title", p.title).put("backdrop", p.backdrop)
                        .put("meta", p.meta).put("app", p.app == null ? "" : p.app).put("pkg", p.pkg == null ? "" : p.pkg)
                        .put("detailed", p.detailed).put("jellyfin", p.jellyfinId == null ? "" : p.jellyfinId));
            }
            cache.edit().putString("picks", a.toString()).putInt("period", period).putLong("listAt", listAt)
                    .putString("language", listLanguage)
                    .putLong("keyStamp", keyStamp).putInt("version", CACHE_VERSION).apply();
        } catch (Exception ignored) {
        }
    }

    private static List<Pick> parse(JSONArray a) {
        List<Pick> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Pick p = new Pick();
            p.id = o.optInt("id");
            p.kind = o.optString("kind");
            p.title = o.optString("title");
            p.backdrop = o.optString("backdrop");
            p.meta = o.optString("meta");
            p.app = o.optString("app").isEmpty() ? null : o.optString("app");
            p.pkg = o.optString("pkg").isEmpty() ? null : o.optString("pkg");
            p.detailed = o.optBoolean("detailed");
            p.jellyfinId = o.optString("jellyfin").isEmpty() ? null : o.optString("jellyfin");
            out.add(p);
        }
        return out;
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
