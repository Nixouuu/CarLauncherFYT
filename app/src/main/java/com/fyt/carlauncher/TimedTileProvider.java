package com.fyt.carlauncher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.MapTileProviderBasic;
import org.osmdroid.tileprovider.modules.CantContinueException;
import org.osmdroid.tileprovider.modules.IFilesystemCache;
import org.osmdroid.tileprovider.modules.INetworkAvailablityCheck;
import org.osmdroid.tileprovider.modules.MapTileDownloader;
import org.osmdroid.tileprovider.modules.TileDownloader;
import org.osmdroid.tileprovider.tilesource.BitmapTileSourceBase;
import org.osmdroid.tileprovider.tilesource.ITileSource;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Tuiles de la carte avec un délai maximum par téléchargement.
 *
 * osmdroid n'en met aucun : si le réseau coupe ou si l'autoradio s'endort en plein téléchargement, le fil peut
 * attendre sans fin. Il n'y en a que 2 à 4 : une fois tous bloqués, plus aucune tuile n'arrive tant que le
 * launcher n'est pas relancé, alors qu'il reste ouvert des jours.
 */
final class TimedTileProvider extends MapTileProviderBasic {

    private static final int CONNECT_TIMEOUT_MS = 8000, READ_TIMEOUT_MS = 12_000;

    TimedTileProvider(Context context, ITileSource source) {
        super(context, source);
    }

    @Override
    protected MapTileDownloader createDownloaderProvider(INetworkAvailablityCheck network, ITileSource source) {
        MapTileDownloader d = super.createDownloaderProvider(network, source);
        d.setTileDownloader(new Downloader());
        return d;
    }

    /** Même travail que la classe d'osmdroid (cache disque compris), avec délais. Redirections suivies par Android. */
    private static final class Downloader extends TileDownloader {

        @Override
        public Drawable downloadTile(long index, int redirects, String url, IFilesystemCache cache,
                                     OnlineTileSourceBase source) throws CantContinueException {
            if (TextUtils.isEmpty(url)) return null;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(CONNECT_TIMEOUT_MS);
                c.setReadTimeout(READ_TIMEOUT_MS);
                c.setRequestProperty(Configuration.getInstance().getUserAgentHttpHeader(),
                        Configuration.getInstance().getUserAgentValue());
                if (c.getResponseCode() != 200) return null;
                ByteArrayOutputStream buf = new ByteArrayOutputStream(64 * 1024);
                try (InputStream in = c.getInputStream()) {
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) > 0) buf.write(b, 0, n);
                }
                ByteArrayInputStream data = new ByteArrayInputStream(buf.toByteArray());
                if (cache != null) {
                    cache.saveFile(source, index, data,
                            source.getTileSourcePolicy().computeExpirationTime(c, System.currentTimeMillis()));
                    data.reset();
                }
                return source.getDrawable(data);
            } catch (BitmapTileSourceBase.LowMemoryException e) {
                throw new CantContinueException(e);   // osmdroid vide alors sa file d'attente
            } catch (Exception e) {
                return null;   // réseau coupé : osmdroid redemandera la tuile
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }
}
