package com.fyt.carlauncher;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.PointF;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.mapbox.mapboxsdk.Mapbox;
import com.mapbox.mapboxsdk.camera.CameraPosition;
import com.mapbox.mapboxsdk.camera.CameraUpdateFactory;
import com.mapbox.mapboxsdk.geometry.LatLng;
import com.mapbox.mapboxsdk.maps.MapboxMap;
import com.mapbox.mapboxsdk.maps.MapboxMapOptions;
import com.mapbox.mapboxsdk.maps.Style;
import com.mapbox.mapboxsdk.style.layers.LineLayer;
import com.mapbox.mapboxsdk.style.layers.Property;
import com.mapbox.mapboxsdk.style.layers.PropertyFactory;
import com.mapbox.mapboxsdk.style.sources.GeoJsonSource;
import com.mapbox.geojson.LineString;
import com.mapbox.geojson.Point;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.TileSystem;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Carte vectorielle dessinée par la puce graphique : noms de rues toujours à l'endroit, couleurs de l'app,
 * vue inclinée.
 *
 * Elle est placée sous la carte osmdroid, devenue transparente : celle-ci garde les gestes, le zoom et le suivi
 * de la voiture (LiveMap), et sa caméra est recopiée ici à chaque image. Si la carte vectorielle ne démarre pas,
 * il suffit donc de rallumer les images d'osmdroid (Listener.onFailed).
 */
final class GlMap {

    static final String KEY_ENABLED = "gl_map";
    /** Démarrages ratés de suite (plantage de la puce graphique compris), pour la version KEY_VERSION. */
    private static final String KEY_FAILS = "gl_map_fails", KEY_VERSION = "gl_map_version";
    private static final int MAX_FAILS = 2;
    private static final long START_TIMEOUT_MS = 25_000;

    private static final double TILT = 45;
    private static final String ROUTE = "route";

    interface Listener {
        void onFailed();
    }

    private final Activity activity;
    private final MapView osm;
    private final SharedPreferences prefs;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final com.mapbox.mapboxsdk.maps.MapView view;
    private final ImageView car;
    private final Vehicle vehicle;
    private MapboxMap map;
    private GeoJsonSource routeSource;
    private List<GeoPoint> route;
    private boolean visible, rendered, destroyed;
    private double tilt;
    // Passage suivi / vue d'ensemble : la carte tourne en douceur au lieu de sauter.
    private boolean wasFollowing = true;
    private double bearingShown, bearingLag;
    private String state = "démarrage";

    static boolean isAllowed(SharedPreferences prefs) {
        if (!prefs.getBoolean(KEY_ENABLED, false) || !StadiaApi.hasKey()) return false;
        // Nouvelle version de l'app : on redonne sa chance à la carte vectorielle.
        return prefs.getInt(KEY_VERSION, 0) != BuildConfig.VERSION_CODE || prefs.getInt(KEY_FAILS, 0) < MAX_FAILS;
    }

    static void retry(SharedPreferences prefs) {
        prefs.edit().remove(KEY_FAILS).apply();
    }

    GlMap(Activity activity, MapView osm, SharedPreferences prefs, Vehicle vehicle, Listener listener) {
        this.vehicle = vehicle;
        this.activity = activity;
        this.osm = osm;
        this.prefs = prefs;
        this.listener = listener;
        int fails = prefs.getInt(KEY_VERSION, 0) == BuildConfig.VERSION_CODE ? prefs.getInt(KEY_FAILS, 0) : 0;
        // Écrit tout de suite : un plantage de la puce graphique ne laisse pas le temps de le noter après.
        prefs.edit().putInt(KEY_VERSION, BuildConfig.VERSION_CODE).putInt(KEY_FAILS, fails + 1).commit();

        Mapbox.getInstance(activity.getApplicationContext());
        // TextureView : la seule façon d'avoir les coins arrondis de la carte.
        MapboxMapOptions options = MapboxMapOptions.createFromAttributes(activity)
                .textureMode(true).foregroundLoadColor(0xFF141923)
                .setPrefetchesTiles(false)   // radio de 1 Go : pas de tuiles gardées d'avance
                .compassEnabled(false).logoEnabled(false).attributionEnabled(false);
        view = new com.mapbox.mapboxsdk.maps.MapView(activity, options);
        view.onCreate(null);
        view.setMaximumFps(30);
        ViewGroup parent = (ViewGroup) osm.getParent();
        int index = parent.indexOfChild(osm);
        parent.addView(view, index, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        car = new ImageView(activity);
        car.setImageDrawable(vehicle.drawable);
        car.setVisibility(View.INVISIBLE);
        parent.addView(car, index + 1, new FrameLayout.LayoutParams(vehicle.size, vehicle.size));

        view.addOnDidFinishRenderingMapListener(fully -> {
            if (!fully || rendered) return;
            rendered = true;
            state = "active";
            prefs.edit().putInt(KEY_FAILS, 0).apply();
            handler.removeCallbacks(timeout);
        });
        view.getMapAsync(m -> {
            if (destroyed) return;
            map = m;
            m.getUiSettings().setAllGesturesEnabled(false);   // gestes : osmdroid, par-dessus
            m.setStyle(new Style.Builder().fromJson(readStyle()), this::styleReady);
        });
    }

    private final Runnable timeout = () -> {
        // Sans Internet, la carte n'a rien à dessiner non plus avec osmdroid : ce n'est pas un échec de la puce.
        if (map != null && map.getStyle() != null) {
            state = "active, en attente d’images";
            GlMap.this.prefs.edit().putInt(KEY_FAILS, 0).apply();
        } else {
            state = "aucune image";
            GlMap.this.listener.onFailed();
        }
    };

    private String readStyle() {
        try (InputStream in = activity.getAssets().open("map_style.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8").replace("__KEY__", StadiaApi.KEY);
        } catch (java.io.IOException e) {
            return "{}";
        }
    }

    private void styleReady(Style style) {
        if (destroyed) return;
        routeSource = new GeoJsonSource(ROUTE);
        style.addSource(routeSource);
        addRouteLayer(style, "route-glow", 0x552E93FF, 26f, 10f);
        addRouteLayer(style, "route-casing", 0xFF0B4CA3, 16f, 0f);
        addRouteLayer(style, "route-line", 0xFF3B9BFF, 11f, 0f);
        setRoute(route);
        osm.invalidate();
    }

    /** Sous les noms de rues, pour qu'ils restent lisibles sur le trajet. */
    private void addRouteLayer(Style style, String id, int color, float width, float blur) {
        LineLayer layer = new LineLayer(id, ROUTE);
        layer.setProperties(PropertyFactory.lineColor(color), PropertyFactory.lineWidth(width),
                PropertyFactory.lineBlur(blur),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND));
        style.addLayerBelow(layer, "road-name-minor");
    }

    void setRoute(List<GeoPoint> points) {
        route = points;
        if (routeSource == null) return;
        List<Point> out = new ArrayList<>();
        if (points != null) for (GeoPoint p : points) out.add(Point.fromLngLat(p.getLongitude(), p.getLatitude()));
        routeSource.setGeoJson(LineString.fromLngLats(out));
    }

    /** Recopie la caméra d'osmdroid (appelé à chaque dessin de sa carte). */
    void sync(boolean following, boolean hasCar, double carLat, double carLon, float carBearing) {
        if (map == null || !visible) return;
        Projection p = osm.getProjection();
        double target = following ? TILT : 0;
        tilt += (target - tilt) * 0.12;
        if (Math.abs(target - tilt) < 0.5) tilt = target;
        else osm.postInvalidateDelayed(33);
        double bearing = -p.getOrientation();
        if (following != wasFollowing) {
            wasFollowing = following;
            bearingLag = Math.IEEEremainder(bearingShown - bearing, 360);
        }
        bearingLag = Math.abs(bearingLag) < 0.3 ? 0 : bearingLag * 0.9;
        if (bearingLag != 0) osm.postInvalidateDelayed(33);
        bearing += bearingLag;
        bearingShown = bearing;
        float density = activity.getResources().getDisplayMetrics().density;
        // osmdroid : tuiles de getTileSize() pixels ; MapLibre : tuiles de 512 dp.
        double zoom = p.getZoomLevel() + Math.log(TileSystem.getTileSize() / (512.0 * density)) / Math.log(2);
        GeoPoint c = p.getCurrentCenter();
        double shift = 2.0 * (p.getScreenCenterY() - osm.getHeight() / 2.0);
        map.moveCamera(CameraUpdateFactory.newCameraPosition(new CameraPosition.Builder()
                .target(new LatLng(c.getLatitude(), c.getLongitude()))
                .zoom(Math.max(0, zoom))
                .bearing(bearing)
                .tilt(tilt)
                .padding(0, Math.max(0, shift), 0, 0)
                .build()));
        if (!hasCar) return;
        PointF at = map.getProjection().toScreenLocation(new LatLng(carLat, carLon));
        car.setVisibility(View.VISIBLE);
        car.setTranslationX(at.x - car.getWidth() / 2f);
        car.setTranslationY(at.y - car.getHeight() / 2f);
        car.setRotation(vehicle.turn((float) (carBearing - bearing)));
    }

    void start() {
        if (visible) return;
        visible = true;
        view.onStart();
        view.onResume();
        if (!rendered) handler.postDelayed(timeout, START_TIMEOUT_MS);
        osm.invalidate();
    }

    void stop() {
        if (!visible) return;
        visible = false;
        handler.removeCallbacks(timeout);
        view.onPause();
        view.onStop();
    }

    void trimMemory() {
        view.onLowMemory();
    }

    void destroy() {
        if (destroyed) return;
        stop();
        destroyed = true;
        // Fermeture normale avant la première image : pas un échec.
        if (!rendered && !"aucune image".equals(state)) {
            prefs.edit().putInt(KEY_FAILS, Math.max(0, prefs.getInt(KEY_FAILS, 1) - 1)).apply();
        }
        ViewGroup parent = (ViewGroup) view.getParent();
        if (parent != null) {
            parent.removeView(car);
            parent.removeView(view);
        }
        view.onDestroy();
    }

    String state() {
        return state;
    }
}
