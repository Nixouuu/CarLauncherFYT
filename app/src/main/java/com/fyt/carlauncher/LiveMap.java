package com.fyt.carlauncher;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.content.pm.PackageManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.TextView;

import org.osmdroid.tileprovider.BitmapPool;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.TileSystem;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Overlay;
import org.osmdroid.views.overlay.Polyline;

import java.util.List;

/**
 * Carte + position de la voiture + vitesse.
 *
 * - GPS demandé à chaque fix (≈1 Hz).
 * - Entre deux fix, la voiture glisse en continu (~30 i/s) vers l'endroit où elle sera au prochain fix
 *   (position GPS + vitesse × intervalle) : sans cette anticipation, elle était dessinée ~1 s en retard
 *   (≈15 m à 50 km/h), donc toujours décalée derrière la vraie voiture.
 * - Zoom automatique : plus on roule vite, plus la carte montre loin devant ; en guidage, elle s'ouvre pour
 *   montrer le prochain virage ~40 s avant, puis se rapproche à mesure qu'il arrive (voir desiredZoom).
 * - En guidage, la voiture est collée au tracé de l'itinéraire et orientée comme la route (voir Navigator.snapped).
 * - Vitesse affichée telle que mesurée à chaque fix (pas d'interpolation entre deux valeurs),
 *   0 à l'arrêt (hystérésis 3/5 km/h), « -- » si plus de signal GPS depuis 4 s.
 * - Carte toujours sombre (Stadia, ou OpenStreetMap filtré, voir MapTiles).
 */
final class LiveMap implements LocationListener {

    private static final double DEFAULT_LAT = 45.5017;   // Montréal
    private static final double DEFAULT_LON = -73.5673;
    private static final double DEFAULT_ZOOM = 16.0;

    private static final float START_MOVING_KMH = 5f;    // en dessous, on reste « à l'arrêt »
    private static final float STOP_MOVING_KMH = 3f;     // en dessous, on repasse « à l'arrêt »
    private static final float MAX_ACCURACY_M = 30f;     // fix plus imprécis : ignoré pour la vitesse
    private static final long GPS_STALE_MS = 4000;
    /**
     * Plus aucune position GPS : on se désabonne puis se réabonne, ce qui redémarre la puce (redemander sans se
     * désabonner ne fait rien si Android la croit déjà en marche). Délais de plus en plus longs : relancer trop
     * souvent couperait une recherche de satellites en cours, par exemple dans un garage.
     */
    private static final long[] GPS_RESET_MS = {60_000, 3 * 60_000, 10 * 60_000, 30 * 60_000};
    /** Des satellites sont captés : la puce travaille, on la laisse chercher jusqu'à ce délai. */
    private static final long GPS_SEARCH_MAX_MS = 10 * 60_000;
    /** Au-delà, une position est trop vieille pour en faire le départ d'un trajet. */
    private static final long FRESH_FIX_MS = 2 * 60_000;
    /** Un peu moins que 2 images d'écran (33 ms), pour ne pas en sauter une de plus à cause de l'arrondi. */
    private static final long FRAME_MS = 28;
    /** Anticipation maximale (m) quand on prolonge en ligne droite hors guidage. */
    private static final float MAX_LEAD_M = 60f;

    // ---- Zoom automatique
    private static final double MIN_AUTO_ZOOM = 14.0, MAX_AUTO_ZOOM = 17.5;
    /** Route visible devant la voiture, en secondes de conduite. */
    private static final double AHEAD_S = 25;
    /** Le prochain virage est montré à partir de ce nombre de secondes avant d'y être. */
    private static final double MANEUVER_AHEAD_S = 40;
    /**
     * Zoom lent, vite, lent : il accélère jusqu'à mi-chemin puis freine autant (courbe quadratique).
     * ZOOM_S : durée d'un grand changement ; ZOOM_ACCEL : accélération minimale (niveaux/s²).
     */
    private static final double ZOOM_S = 3, ZOOM_ACCEL = 0.45;
    /** Après un zoom au doigt, le zoom automatique attend ce délai. */
    private static final long MANUAL_ZOOM_MS = 20_000;
    /** Carte déplacée au doigt : retour automatique sur la voiture après ce délai, si elle roule. */
    private static final long AUTO_RECENTER_MS = 12_000;

    /** Fournit la position collée au trajet (guidage) : {lat, lon, cap} ou null. */
    interface Snapper {
        double[] snapped(double aheadM);
    }

    private Snapper snapper;

    void setSnapper(Snapper s) {
        snapper = s;
    }

    // ---- Statistiques GPS pour le diagnostic (aucune coordonnée : le rapport est public)
    private int statFixes, statWithBearing, statWithSpeed, statSnapped;
    private long statIntervalSumMs, statIntervalCount;
    private float statLastAccuracy = -1f, statLastSpeedKmh = -1f;
    private String statProvider = "aucun";
    private long statFrameSumMs, statFrameCount;

    private final Activity activity;
    private final MapView map;
    private final TextView tvSpeed;
    private final View btnRecenter;
    private final LocationManager locationManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Marker marker;
    private Vehicle vehicle;
    private GlMap gl;
    // Glissement en cours entre deux positions GPS
    private boolean animating;
    private double animFromLat, animFromLon, animToLat, animToLon;
    private float animFromBearing, animBearingDelta;
    private long animStartAt, animDurationMs;

    // Zoom automatique
    private final View navBanner;
    private boolean navMode, zooming;
    private double zoomShown, zoomSpeed, zoomAccel;
    private double zoomSpeedMs;
    private double nextManeuverM = -1;
    private long manualZoomUntil, lastTouchAt, lastUpAt;
    private boolean following = true;
    /** Abonné aux positions GPS. */
    private boolean started;
    /** Carte à l'écran (accueil au premier plan). */
    private boolean visible;

    // Position actuellement affichée (peut être en cours d'animation)
    private boolean hasPosition;
    private double shownLat, shownLon;
    private float shownBearing;
    private float shownSpeed = -1f;

    private Location lastFix;
    private long lastGpsFixAt;
    private long subscribedAt, resetAt;
    private int resetStep, statResets;
    // Satellites captés (diagnostic, et pour ne pas relancer une puce qui cherche)
    private int satellites;
    private long satellitesAt;
    private boolean gnssRegistered;
    private String gpsError;
    private boolean moving;
    // Déplacement réel, sans se fier à la vitesse annoncée : certains GPS donnent 0 km/h en roulant.
    private static final long STILL_MS = 10000;
    private Location stillAt;
    private long lastMovedAt = -STILL_MS;
    private long lastFrameAt;

    LiveMap(Activity activity, MapView map, TextView tvSpeed, View btnRecenter) {
        this.activity = activity;
        this.map = map;
        this.tvSpeed = tvSpeed;
        this.btnRecenter = btnRecenter;
        this.navBanner = activity.findViewById(R.id.navBanner);
        this.locationManager = (LocationManager) activity.getSystemService(Activity.LOCATION_SERVICE);
    }

    void setup(SharedPreferences prefs) {
        map.setTileProvider(new TimedTileProvider(activity.getApplicationContext(), MapTiles.SOURCE));
        map.setTilesScaledToDpi(false);
        map.setMultiTouchControls(true);
        map.setBuiltInZoomControls(false);
        // Pas d'inertie après un glissé : la carte ne continue pas de bouger quand on recentre.
        map.setFlingEnabled(false);
        // Voiture placée sous le centre (à ~72 % de la hauteur) pour voir plus loin devant.
        map.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) map.setMapCenterOffset(0, Math.round((b - t) * 0.22f));
        });
        map.setMinZoomLevel(3.0);
        map.setMaxZoomLevel(19.5);
        map.setHorizontalMapRepetitionEnabled(false);
        map.setVerticalMapRepetitionEnabled(false);
        applyTiles(StadiaApi.hasKey());
        if (StadiaApi.hasKey()) {
            StadiaApi.checkTiles((ok, err) -> {
                if (Boolean.TRUE.equals(ok)) return;
                closeGl();   // clé refusée : la carte vectorielle n'aurait aucune donnée
                applyTiles(false);
            });
        }
        map.getOverlayManager().getTilesOverlay().setLoadingBackgroundColor(0xFF1C1C1E);
        map.getOverlayManager().getTilesOverlay().setLoadingLineColor(0xFF1C1C1E);
        map.getController().setZoom(DEFAULT_ZOOM);
        map.getController().setCenter(new GeoPoint(DEFAULT_LAT, DEFAULT_LON));

        marker = new Marker(map);
        vehicle = new Vehicle(activity, prefs);
        marker.setIcon(vehicle.drawable);
        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        marker.setFlat(false);
        marker.setInfoWindow(null);
        marker.setOnMarkerClickListener((m, v) -> true);
        map.getOverlays().add(marker);
        if (GlMap.isAllowed(prefs)) {
            try {
                gl = new GlMap(activity, map, prefs, vehicle, this::closeGl);
                useOsmdroidDrawing(false);
            } catch (RuntimeException | LinkageError e) {   // bibliothèque graphique absente ou refusée
                glError = e.getClass().getSimpleName();
                gl = null;
            }
        }
        map.getOverlays().add(new Overlay() {
            @Override
            public void draw(Canvas c, Projection p) {
                if (gl != null) gl.sync(following, hasPosition, shownLat, shownLon, shownBearing);
            }
        });

        final int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        map.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                long now = SystemClock.uptimeMillis();
                lastTouchAt = now;
                if (e.getPointerCount() > 1) manualZoomUntil = now + MANUAL_ZOOM_MS;   // zoom à deux doigts
                handler.removeCallbacks(autoRecenter);
                handler.postDelayed(autoRecenter, AUTO_RECENTER_MS);
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (now - lastUpAt < 350) manualZoomUntil = now + MANUAL_ZOOM_MS;   // double appui = zoom
                        downX = e.getX();
                        downY = e.getY();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        // Un glissé à un doigt = l'utilisateur explore la carte : on arrête de suivre.
                        if (following && e.getPointerCount() == 1
                                && (Math.abs(e.getX() - downX) > slop || Math.abs(e.getY() - downY) > slop)) {
                            setFollowing(false);
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        lastUpAt = now;
                        break;
                    default:
                        break;
                }
                return false;
            }
        });
    }

    private String glError = "éteinte";

    /** Carte vectorielle abandonnée : osmdroid redessine tout lui-même. */
    private void closeGl() {
        if (gl == null) return;
        glError = gl.state();
        gl.destroy();
        gl = null;
        useOsmdroidDrawing(true);
    }

    private void useOsmdroidDrawing(boolean on) {
        map.getOverlayManager().getTilesOverlay().setEnabled(on);
        marker.setEnabled(on);
        for (Overlay o : map.getOverlays()) if (o instanceof Polyline) o.setEnabled(on);
        map.invalidate();
    }

    /** Trajet à dessiner, ou null. Les lignes osmdroid du Navigator ne servent que sans carte vectorielle. */
    void setRoute(List<GeoPoint> points) {
        if (gl == null) return;
        gl.setRoute(points);
        useOsmdroidDrawing(false);
    }

    /** L'auto est arrêtée, d'après une position GPS récente. */
    boolean isStopped() {
        return !isMoving() && shownSpeed >= 0 && lastGpsFixAt > 0
                && SystemClock.elapsedRealtime() - lastGpsFixAt < GPS_STALE_MS;
    }

    boolean isMoving() {
        return moving || SystemClock.elapsedRealtime() - lastMovedAt < STILL_MS;
    }

    void destroy() {
        if (gl != null) gl.destroy();
        gl = null;
    }

    interface LocationObserver {
        void onLocation(Location loc);
    }

    private LocationObserver observer;
    private Location lastAccepted;

    void setLocationObserver(LocationObserver o) {
        observer = o;
    }

    /** Dernière position reçue (GPS de préférence), ou dernière connue du système. */
    Location lastLocation() {
        if (lastAccepted != null) return lastAccepted;
        if (locationManager == null || !hasPermission()) return null;
        try {
            Location l = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            return l != null ? l : locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
        } catch (SecurityException e) {
            return null;
        }
    }

    /** Vrai si la position a moins de 2 minutes. */
    static boolean isFresh(Location l) {
        return l != null
                && SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos() < FRESH_FIX_MS * 1_000_000L;
    }

    /** Mode navigation : zoom réglé sur la vitesse et le prochain virage, et suivi de la voiture. */
    void setNavigationMode(boolean on) {
        navMode = on;
        if (!on) nextManeuverM = -1;
        if (Double.isNaN(desiredZoom())) map.getController().setZoom(DEFAULT_ZOOM);
        recenter();
    }

    /** Distance (m) jusqu'au prochain virage du trajet, ou -1 si inconnue. */
    void setNextManeuver(double meters) {
        nextManeuverM = meters;
    }

    /**
     * Zoom qui montre assez de route devant la voiture : AHEAD_S secondes à la vitesse actuelle.
     * Virage proche : juste assez large pour le voir, donc de plus en plus rapproché en arrivant dessus.
     * @return NaN tant que la carte n'est pas affichée ou qu'on n'a pas de position.
     */
    private double desiredZoom() {
        int h = map.getHeight();
        if (h <= 0 || !hasPosition) return Double.NaN;
        double v = zoomSpeedMs;
        double ahead = Math.max(navMode ? 220 : 450, v * AHEAD_S);
        if (navMode && nextManeuverM >= 0 && nextManeuverM <= v * MANEUVER_AHEAD_S + 150) {
            double min = Math.max(180, v * 10);
            double max = Math.max(220, v * (MANEUVER_AHEAD_S + 5));
            ahead = Math.max(min, Math.min(max, nextManeuverM * 1.25));
        }
        // Voiture à 72 % de la hauteur ; le bandeau de consigne cache le haut de la carte.
        double px = h * 0.72;
        if (navBanner != null && navBanner.getVisibility() == View.VISIBLE) px -= navBanner.getBottom();
        px = Math.max(px, h * 0.35);
        double zoom = Math.log(TileSystem.GroundResolution(shownLat, 0.0) * px / ahead) / Math.log(2);
        return Math.max(MIN_AUTO_ZOOM, Math.min(MAX_AUTO_ZOOM, zoom));
    }

    /** Rapproche doucement le zoom affiché du zoom voulu (appelé à chaque image pendant le suivi). */
    private long traceAt;
    private void stepZoom(long dtMs) {
        long now = SystemClock.uptimeMillis();
        if (now - traceAt > 900) {
            traceAt = now;
            android.util.Log.i("ZOOMTRACE", "suivi=" + following + " nav=" + navMode + " en cours=" + zooming + " dt=" + dtMs
                    + " voulu=" + desiredZoom() + " affiche=" + map.getZoomLevelDouble() + " interne=" + zoomShown + " vitesse=" + zoomSpeed
                    + " accel=" + zoomAccel + " virage=" + nextManeuverM + " kmh=" + shownSpeed + " toucher=" + (now - lastTouchAt) + " manuel=" + (manualZoomUntil - now));
        }
        if (!following || now < manualZoomUntil || now - lastTouchAt < 1500) {
            zooming = false;
            return;
        }
        double target = desiredZoom();
        if (Double.isNaN(target)) return;
        double current = map.getZoomLevelDouble();
        if (!zooming) {
            if (Math.abs(target - current) < 0.2) return;   // petite variation de vitesse : la carte ne bouge pas
            startZoom(current, target);
        }
        double dt = Math.min(dtMs, 250) / 1000.0;
        double left = target - zoomShown;
        // Vitesse la plus haute qui permet encore de s'arrêter pile sur la cible, même si elle a changé en route.
        double wanted = Math.signum(left) * Math.sqrt(2 * zoomAccel * Math.abs(left));
        double change = 1.5 * zoomAccel * dt;
        if (Math.abs(wanted) > Math.abs(zoomSpeed) && wanted * zoomSpeed >= 0) change = zoomAccel * dt;
        zoomSpeed += Math.max(-change, Math.min(change, wanted - zoomSpeed));
        double step = zoomSpeed * dt;
        boolean reached = Math.abs(left) < 0.004 || (step * left > 0 && Math.abs(step) >= Math.abs(left));
        zoomShown = reached ? target : zoomShown + step;
        // osmdroid : par petits pas, car chaque changement refait la mise en page de ses images.
        if (reached || gl != null || Math.abs(zoomShown - current) >= 0.03) map.getController().setZoom(zoomShown);
        if (reached) zooming = false;
    }

    /** Durée à demander à Android pour obtenir la vraie durée voulue : cet autoradio joue ses animations 2 fois trop vite. */
    static long realDuration(Activity a, long ms) {
        float scale = Settings.Global.getFloat(a.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        return scale > 0 ? Math.round(ms / scale) : ms;
    }

    private void startZoom(double from, double to) {
        zooming = true;
        zoomShown = from;
        zoomSpeed = 0;
        zoomAccel = Math.max(ZOOM_ACCEL, 4 * Math.abs(to - from) / (ZOOM_S * ZOOM_S));
    }

    /** Carte déplacée au doigt puis laissée là : sans ça, elle ne suivait plus la voiture. */
    private final Runnable autoRecenter = new Runnable() {
        @Override
        public void run() {
            if (!visible || following) return;
            if (moving) recenter();
            else handler.postDelayed(this, AUTO_RECENTER_MS);
        }
    };

    MapView map() {
        return map;
    }

    /** Fond de carte : Stadia (sombre) si la clé est valide, sinon OpenStreetMap assombri. */
    private void applyTiles(boolean stadia) {
        if (stadia) {
            map.setTilesScaleFactor(MapTiles.STADIA_SCALE);
            map.setTileSource(MapTiles.stadiaDark());
            map.getOverlayManager().getTilesOverlay().setColorFilter(null);
        } else {
            map.setTilesScaleFactor(MapTiles.SCALE);
            map.setTileSource(MapTiles.SOURCE);
            map.getOverlayManager().getTilesOverlay().setColorFilter(MapTiles.darkFilter());
        }
        if (attribution != null) {
            attribution.setText(stadia ? R.string.map_attribution_stadia : R.string.map_attribution);
        }
    }

    private TextView attribution;

    void setAttributionView(TextView v) {
        attribution = v;
    }

    /** Aperçu d'un trajet entier : on arrête de suivre la voiture, carte nord en haut (bouton recentrer visible). */
    void showOverview() {
        map.getController().stopAnimation(false);
        stopGlide();
        setFollowing(false);
        map.setMapOrientation(0f, false);
        if (hasPosition) turnMarker(shownBearing);
    }

    /** Revient à la voiture d'un coup : pas d'animation qui se battrait avec le suivi en direct. */
    void recenter() {
        map.getController().stopAnimation(false);
        setFollowing(true);
        manualZoomUntil = 0;
        zooming = false;
        lastTouchAt = 0;
        double zoom = desiredZoom();
        if (hasPosition) applyFrame(shownLat, shownLon, shownBearing);
        if (Double.isNaN(zoom)) return;
        startZoom(map.getZoomLevelDouble(), zoom);
        keepZooming();
    }

    /** Sans déplacement en cours, rien d'autre ne fait avancer le zoom : on l'anime sur place. */
    private void keepZooming() {
        if (!zooming || !hasPosition || !visible || animating) return;
        animateTo(shownLat, shownLon, shownBearing, 0);
        animDurationMs = (long) (ZOOM_S * 1300);
    }

    private void setFollowing(boolean follow) {
        following = follow;
        btnRecenter.setVisibility(follow ? View.GONE : View.VISIBLE);
    }

    // ---------------------------------------------------------------- cycle de vie

    /** Carte visible (retour à l'accueil). */
    void start() {
        map.onResume();
        if (gl != null) gl.start();
        visible = true;
        // GPS resté actif en arrière-plan pendant un guidage : on replace la voiture sur sa dernière position.
        if (lastAccepted != null && hasPosition) {
            applyFrame(lastAccepted.getLatitude(), lastAccepted.getLongitude(), shownBearing);
        }
        subscribe();
        handler.removeCallbacks(staleWatchdog);
        handler.post(staleWatchdog);
        handler.removeCallbacks(autoRecenter);
        if (!following) handler.postDelayed(autoRecenter, AUTO_RECENTER_MS);
    }

    /**
     * Abonnement GPS. Fait même si le GPS est désactivé à cet instant : Android envoie les positions dès
     * qu'il est réactivé (avant, un GPS éteint au démarrage laissait la carte sans position).
     */
    private void subscribe() {
        if (started || locationManager == null || !hasPermission()) return;
        started = true;
        try {
            if (!hasPosition) {
                Location last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (last == null) last = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (last != null) jumpTo(last);
            }
        } catch (SecurityException | IllegalArgumentException ignored) {
        }
        subscribedAt = resetAt = SystemClock.elapsedRealtime();
        resetStep = 0;
        requestUpdates();
        if (!gnssRegistered) {
            try {
                gnssRegistered = locationManager.registerGnssStatusCallback(gnss, handler);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private final GnssStatus.Callback gnss = new GnssStatus.Callback() {
        @Override
        public void onSatelliteStatusChanged(GnssStatus s) {
            int n = 0;
            for (int i = 0; i < s.getSatelliteCount(); i++) if (s.getCn0DbHz(i) > 0) n++;
            satellites = n;
            if (n > 0) satellitesAt = SystemClock.elapsedRealtime();
        }
    };

    private void requestUpdates() {
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, this, Looper.getMainLooper());
            gpsError = null;
        } catch (RuntimeException e) {
            gpsError = e.getClass().getSimpleName();
        }
        try {
            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 0f, this, Looper.getMainLooper());
        } catch (RuntimeException ignored) {
        }
    }

    private void reviveGps(long now) {
        if (!started || locationManager == null) return;
        long lastSign = Math.max(lastGpsFixAt, subscribedAt);
        if (now - Math.max(lastSign, resetAt) < GPS_RESET_MS[resetStep]) return;
        boolean searching = satellitesAt > 0 && now - satellitesAt < 10_000;
        if (searching && now - lastSign < GPS_SEARCH_MAX_MS) return;
        resetAt = now;
        resetStep = Math.min(resetStep + 1, GPS_RESET_MS.length - 1);
        statResets++;
        try {
            locationManager.removeUpdates(this);
        } catch (Exception ignored) {
        }
        requestUpdates();
    }

    /** L'autoradio sort de veille : heure et données des satellites rafraîchies, puis délais remis à zéro. */
    void onWake() {
        subscribedAt = resetAt = SystemClock.elapsedRealtime();
        resetStep = 0;
        if (locationManager == null) return;
        try {
            locationManager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", new Bundle());
            locationManager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_xtra_injection", new Bundle());
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * Carte cachée (autre écran devant l'accueil).
     * @param keepGps vrai pendant un guidage : les positions continuent d'arriver pour les consignes,
     *                la détection de sortie de route et l'arrivée ; seul le dessin de la carte s'arrête.
     */
    void stop(boolean keepGps) {
        map.onPause();
        if (gl != null) gl.stop();
        visible = false;
        handler.removeCallbacks(autoRecenter);
        stopGlide();
        if (keepGps) return;   // la surveillance du GPS continue aussi
        handler.removeCallbacks(staleWatchdog);
        started = false;
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
                locationManager.unregisterGnssStatusCallback(gnss);
            } catch (Exception ignored) {
            }
            gnssRegistered = false;
        }
    }

    /**
     * Mémoire basse et carte cachée : on libère ses images (relues sur le disque au retour). osmdroid les garde
     * d'abord dans une réserve, remplie en arrière-plan : on la vide un peu plus tard.
     */
    void trimMemory() {
        if (visible) return;
        if (gl != null) gl.trimMemory();
        map.getTileProvider().clearTileCache();
        handler.postDelayed(() -> BitmapPool.getInstance().clearBitmapPool(), 1500);
    }

    void onPermissionResult() {
        if (visible) subscribe();
    }

    private boolean hasPermission() {
        return activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private final Runnable staleWatchdog = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.elapsedRealtime();
            if (now - lastGpsFixAt > GPS_STALE_MS) {
                shownSpeed = -1f;
                moving = false;
                tvSpeed.setText(R.string.speed_none);
            }
            reviveGps(now);
            handler.postDelayed(this, 1000);
        }
    };

    // ---------------------------------------------------------------- localisation

    @Override
    public void onLocationChanged(Location loc) {
        if (loc == null) return;
        long now = SystemClock.elapsedRealtime();
        boolean gps = LocationManager.GPS_PROVIDER.equals(loc.getProvider());
        if (gps) {
            lastGpsFixAt = now;
            resetStep = 0;
            if (stillAt == null) {
                stillAt = loc;
            } else if (stillAt.distanceTo(loc) > Math.max(15f, loc.hasAccuracy() ? loc.getAccuracy() : 0f)) {
                stillAt = loc;
                lastMovedAt = now;
            }
        } else if (now - lastGpsFixAt < 10000) {
            return;   // GPS actif : on ignore le réseau, moins précis
        }
        lastAccepted = loc;
        recordStats(loc, gps);
        if (observer != null) observer.onLocation(loc);   // Navigator d'abord : il met à jour l'accrochage au trajet

        if (!visible) {
            // Accueil caché (guidage en arrière-plan) : rien à dessiner, on garde juste la vitesse et le dernier fix.
            if (gps && lastFix != null) filteredSpeedKmh(loc);
            lastFix = loc;
            return;
        }

        if (!hasPosition || lastFix == null) {
            jumpTo(loc);
            lastFix = loc;
            return;
        }

        float targetSpeed = gps ? filteredSpeedKmh(loc) : -1f;
        // Vitesse affichée immédiatement, telle que mesurée (plus d'interpolation sur 1 s).
        showSpeed(targetSpeed);
        // Vitesse lissée pour le zoom : un coup de frein bref ne fait pas zoomer la carte.
        // Plafonnée : une position aberrante donnerait une vitesse énorme et ouvrirait toute la carte.
        if (targetSpeed >= 0) zoomSpeedMs += 0.35 * (Math.min(targetSpeed, 160f) / 3.6 - zoomSpeedMs);

        long dtMs = (loc.getElapsedRealtimeNanos() - lastFix.getElapsedRealtimeNanos()) / 1_000_000L;

        // À l'arrêt, on ne déplace pas la voiture pour un simple bruit de position.
        double toLat = loc.getLatitude();
        double toLon = loc.getLongitude();
        if (!moving) {
            float[] d = new float[1];
            Location.distanceBetween(shownLat, shownLon, toLat, toLon, d);
            float noise = Math.max(8f, loc.hasAccuracy() ? loc.getAccuracy() : 8f);
            if (d[0] < noise) {
                toLat = shownLat;
                toLon = shownLon;
            }
        }

        float toBearing = shownBearing;
        if (moving && gps && loc.hasBearing()) {
            toBearing = loc.getBearing();
        } else if (moving && lastFix.distanceTo(loc) > 4f) {
            toBearing = lastFix.bearingTo(loc);
        }
        lastFix = loc;

        // Anticipation : on vise l'endroit où la voiture sera au prochain fix (≈ dtMs plus tard).
        if (moving && gps && dtMs > 0 && dtMs <= 3000) {
            float speedMs = loc.hasSpeed() ? loc.getSpeed() : 0f;
            double lead = speedMs * (dtMs / 1000.0);
            double[] snap = snapper != null ? snapper.snapped(lead) : null;
            if (snap != null) {
                // Guidage : collé au tracé, orienté comme la route.
                toLat = snap[0];
                toLon = snap[1];
                toBearing = (float) snap[2];
                statSnapped++;
            } else {
                double l = Math.min(lead, MAX_LEAD_M);
                double rad = Math.toRadians(toBearing);
                toLat += (l * Math.cos(rad)) / 111320.0;
                toLon += (l * Math.sin(rad)) / (111320.0 * Math.cos(Math.toRadians(toLat)));
            }
        } else if (snapper != null) {
            double[] snap = snapper.snapped(0);
            if (snap != null) {
                toLat = snap[0];
                toLon = snap[1];
                // À l'arrêt, seulement si la route part vers le bas de l'écran (départ d'un trajet) : la
                // carte se tourne dans le sens du trajet. Un écart plus petit serait du bruit près d'un coin.
                if (moving || Navigator.angleDiff(shownBearing, (float) snap[2]) > 100) toBearing = (float) snap[2];
                statSnapped++;
            }
        }

        float[] jump = new float[1];
        Location.distanceBetween(shownLat, shownLon, toLat, toLon, jump);
        if (dtMs <= 0 || dtMs > 5000 || jump[0] > 500f) {
            stopGlide();
            applyFrame(toLat, toLon, toBearing);
            keepZooming();
            return;
        }
        animateTo(toLat, toLon, toBearing, dtMs);
    }

    private void recordStats(Location loc, boolean gps) {
        statFixes++;
        statProvider = loc.getProvider();
        if (loc.hasBearing()) statWithBearing++;
        if (loc.hasSpeed()) statWithSpeed++;
        statLastAccuracy = loc.hasAccuracy() ? loc.getAccuracy() : -1f;
        statLastSpeedKmh = loc.hasSpeed() ? loc.getSpeed() * 3.6f : -1f;
        if (gps && lastAccepted != null && lastFix != null) {
            long dt = (loc.getElapsedRealtimeNanos() - lastFix.getElapsedRealtimeNanos()) / 1_000_000L;
            if (dt > 0 && dt < 10000) {
                statIntervalSumMs += dt;
                statIntervalCount++;
            }
        }
    }

    /** Résumé GPS pour l'écran Diagnostic et le rapport GitHub (aucune coordonnée). */
    String stats() {
        int pct = statFixes > 0 ? 100 : 0;
        return "GPS : fix=" + statFixes + " source=" + statProvider
                + " dernier=" + (lastGpsFixAt > 0 ? (SystemClock.elapsedRealtime() - lastGpsFixAt) / 1000 + " s" : "jamais")
                + " abonné=" + started + " visible=" + visible
                + " satellites=" + (satellitesAt > 0 ? satellites + " (il y a "
                        + (SystemClock.elapsedRealtime() - satellitesAt) / 1000 + " s)" : "aucun")
                + " relances=" + statResets + (gpsError != null ? " erreur=" + gpsError : "")
                + " intervalle moyen=" + (statIntervalCount > 0 ? statIntervalSumMs / statIntervalCount + " ms" : "?")
                + " précision=" + (statLastAccuracy >= 0 ? Math.round(statLastAccuracy) + " m" : "?")
                + " vitesse brute=" + (statLastSpeedKmh >= 0 ? Math.round(statLastSpeedKmh) + " km/h" : "?")
                + " avec cap=" + (statFixes > 0 ? statWithBearing * pct / statFixes : 0) + "%"
                + " avec vitesse=" + (statFixes > 0 ? statWithSpeed * pct / statFixes : 0) + "%"
                + " collé au trajet=" + statSnapped
                + " images/s=" + (statFrameSumMs > 0 ? 1000 * statFrameCount / statFrameSumMs : 0)
                + " échelle animations=" + Settings.Global.getFloat(activity.getContentResolver(),
                        Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
                + " zoom=" + String.format(java.util.Locale.ROOT, "%.1f", map.getZoomLevelDouble())
                + " carte vectorielle=" + (gl != null ? gl.state() : glError)
                + " suivi=" + following + " orientation carte=" + Math.round(map.getMapOrientation()) + "°";
    }

    /** Vitesse en km/h avec hystérésis et rejet des fix imprécis. */
    private float filteredSpeedKmh(Location loc) {
        float kmh;
        if (loc.hasSpeed()) {
            kmh = loc.getSpeed() * 3.6f;
            if (Build.VERSION.SDK_INT >= 26 && loc.hasSpeedAccuracy()) {
                // Très basse vitesse indiscernable de son incertitude → considérée nulle (seulement < 7 km/h :
                // au-dessus, on affiche toujours la vraie vitesse mesurée).
                if (loc.getSpeed() < 2f && loc.getSpeed() < 1.5f * loc.getSpeedAccuracyMetersPerSecond()) kmh = 0f;
            }
        } else if (lastFix != null) {
            long dt = (loc.getElapsedRealtimeNanos() - lastFix.getElapsedRealtimeNanos()) / 1_000_000L;
            kmh = dt > 0 ? lastFix.distanceTo(loc) / (dt / 1000f) * 3.6f : 0f;
        } else {
            kmh = 0f;
        }
        if (loc.hasAccuracy() && loc.getAccuracy() > MAX_ACCURACY_M && kmh < 20f) kmh = 0f;

        if (moving) {
            if (kmh < STOP_MOVING_KMH) moving = false;
        } else if (kmh >= START_MOVING_KMH) {
            moving = true;
        }
        return moving ? kmh : 0f;
    }

    private void jumpTo(Location loc) {
        applyFrame(loc.getLatitude(), loc.getLongitude(), shownBearing);
        if (following) map.getController().setCenter(new GeoPoint(shownLat, shownLon));
    }

    /**
     * Glissement vers la prochaine position, image par image avec Choreographer et non ValueAnimator :
     * si les animations sont désactivées dans les options Android de l'autoradio, ValueAnimator saute
     * directement à la fin et la carte n'avance qu'une fois par seconde.
     */
    private void animateTo(double toLat, double toLon, float toBearing, long durationMs) {
        animFromLat = shownLat;
        animFromLon = shownLon;
        animToLat = toLat;
        animToLon = toLon;
        animFromBearing = shownBearing;
        animBearingDelta = shortestAngle(shownBearing, toBearing);
        animStartAt = SystemClock.uptimeMillis();
        // Légèrement plus long que l'intervalle entre fix : la voiture ne marque jamais d'arrêt.
        animDurationMs = Math.min(1600, durationMs + 120);
        if (!animating) {
            animating = true;
            lastFrameAt = animStartAt;
            Choreographer.getInstance().postFrameCallback(glide);
        }
    }

    private void stopGlide() {
        animating = false;
        Choreographer.getInstance().removeFrameCallback(glide);
    }

    private final Choreographer.FrameCallback glide = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!animating) return;
            long t = SystemClock.uptimeMillis();
            float f = Math.min(1f, (t - animStartAt) / (float) animDurationMs);
            long dt = t - lastFrameAt;
            if (f >= 1f || dt >= FRAME_MS) {
                lastFrameAt = t;
                statFrameSumMs += dt;
                statFrameCount++;
                stepZoom(dt);
                applyFrame(animFromLat + (animToLat - animFromLat) * f,
                        animFromLon + (animToLon - animFromLon) * f,
                        animFromBearing + animBearingDelta * f);
            }
            // Le zoom peut durer plus longtemps que le déplacement (auto arrêtée).
            if (f < 1f || zooming) Choreographer.getInstance().postFrameCallback(this);
            else animating = false;
        }
    };

    private void applyFrame(double lat, double lon, float bearing) {
        shownLat = lat;
        shownLon = lon;
        shownBearing = bearing;
        hasPosition = true;
        GeoPoint p = new GeoPoint(lat, lon);
        marker.setPosition(p);
        if (following) {
            // Cap en haut : la carte tourne pour que la route devant la voiture soit toujours vers le haut.
            map.setMapOrientation(-bearing, false);
            map.getController().setCenter(p);
        }
        turnMarker(bearing);
        if (!following) map.invalidate();
    }

    /** Marqueur non « plat » : osmdroid le dessine droit à l'écran, puis le tourne de -rotation. */
    private void turnMarker(float bearing) {
        if (gl == null) marker.setRotation(-vehicle.turn(bearing + map.getMapOrientation()));
    }

    private void showSpeed(float kmh) {
        shownSpeed = kmh;
        if (kmh < 0) {
            tvSpeed.setText(R.string.speed_none);
        } else {
            tvSpeed.setText(String.valueOf(Math.round(kmh)));
        }
    }


    private static float shortestAngle(float from, float to) {
        float d = (to - from) % 360f;
        if (d > 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
}
