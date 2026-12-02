package com.dsh.albiontracker.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.dsh.albiontracker.AppLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Avisos de precio y favoritos: las dos listas «de vigilancia» del usuario.
 *
 * <p>Se agrupan porque son datos pequeños, sin dinero de por medio, y la
 * pantalla de ajustes los borra juntos. Al salir de la clase grande, la
 * comprobación de avisos cumplidos ({@code takeTriggeredAlerts}) ya no arrastra
 * el resto del repositorio: solo consulta el precio con
 * {@link Repository#priceAt(String, String, int)}.</p>
 */
final class AlertRepository {

    /** Fachada dueña de la conexión; aquí nunca se guarda una base propia. */
    private final Repository repository;

    AlertRepository(Repository repository) {
        this.repository = repository;
    }

    /**
     * Base de datos de la fachada: la apertura perezosa ({@code db()}) y
     * {@code close()} viven solo allí, así que es el único punto de verdad de
     * la conexión. Un {@link Repository} cerrado ya no se reabre (M-22): esta
     * llamada lanza {@link IllegalStateException}.
     */
    private SQLiteDatabase db() {
        return repository.database();
    }

    /**
     * Calidad válida del juego (1..5).
     *
     * <p>Se aplica también al leer y al borrar: si la inserción guardó
     * {@code quality=1} para un 0 recibido, borrar con el valor crudo 0 no
     * encontraba la fila y el favorito no se podía quitar.</p>
     */
    private static int clampQuality(int quality) {
        return Math.max(1, Math.min(5, quality));
    }

    public void addAlert(String itemId, String city, int quality, String direction, long target) {
        repository.acquireReader();
        try {
            ContentValues values = new ContentValues();
            values.put("item_id", itemId);
            values.put("city", city);
            values.put("quality", clampQuality(quality));
            values.put("direction", direction);
            values.put("target", target);
            values.put("created_at", System.currentTimeMillis());
            db().insert("alerts", null, values);
        } catch (RuntimeException error) {
            AppLog.log("DB", "addAlert falló: " + error);
        } finally {
            repository.releaseReader();
        }
    }

    public void removeAlert(long id) {
        repository.acquireReader();
        try {
            db().delete("alerts", "_id=?", new String[]{String.valueOf(id)});
        } catch (RuntimeException error) {
            AppLog.log("DB", "removeAlert falló: " + error);
        } finally {
            repository.releaseReader();
        }
    }

    public List<Repository.Alert> alerts() {
        List<Repository.Alert> out = new ArrayList<Repository.Alert>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT a._id, a.item_id, a.city, a.quality, a.direction,"
                    + " a.target, i.name, i.name_es"
                    + " FROM alerts a LEFT JOIN items i ON i.item_id=a.item_id"
                    + " ORDER BY a.created_at DESC", null);
            while (c.moveToNext()) {
                Repository.Alert alert = new Repository.Alert();
                alert.id = c.getLong(0);
                alert.itemId = c.getString(1);
                alert.city = c.getString(2);
                alert.quality = c.getInt(3);
                alert.direction = c.getString(4);
                alert.target = c.getLong(5);
                String name = c.getString(6);
                // Objeto que ya no está en el catálogo (LEFT JOIN sin fila):
                // sin respaldo, los avisadores concatenaban "null · Ciudad".
                // El resto del catálogo usa item_id como respaldo.
                alert.name = (name != null && name.length() > 0) ? name : alert.itemId;
                alert.nameEs = c.getString(7);
                out.add(alert);
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#alerts", error);
            // lista vacía
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /** Avisos cumplidos entregados y pendientes de que el notificador los confirme. */
    private final List<Repository.Alert> pending = new ArrayList<Repository.Alert>();

    /**
     * Avisos que se han cumplido.
     *
     * <p><b>No</b> se borran aquí: se entregan al llamador y este tiene que
     * mostrarlos y llamar después a {@link #confirmTriggeredAlerts()}. Antes se
     * borraban mientras se construía la lista; si el notificador fallaba (o si
     * una consulta posterior lanzaba), el aviso ya no existía y no se mostraba
     * nunca. Sin confirmación siguen en la base y se vuelven a ofrecer.</p>
     */
    public List<Repository.Alert> takeTriggeredAlerts() {
        repository.acquireReader();
        try {
            List<Repository.Alert> triggered = new ArrayList<Repository.Alert>();
            List<Repository.Alert> all = alerts();
            for (int i = 0; i < all.size(); i++) {
                Repository.Alert alert = all.get(i);
                long price = repository.priceAt(alert.city, alert.itemId, alert.quality);
                if (isTriggered(alert.direction, alert.target, price)) {
                    triggered.add(alert);
                }
            }
            pending.clear();
            pending.addAll(triggered);
            return triggered;
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * ¿El precio cumple el objetivo del aviso?
     *
     * <p>Un precio {@code <= 0} significa «sin dato» y nunca dispara. La
     * dirección desconocida se trata como {@code above}, igual que antes.</p>
     */
    static boolean isTriggered(String direction, long target, long price) {
        if (price <= 0L) {
            return false;
        }
        return "below".equals(direction) ? price <= target : price >= target;
    }

    /**
     * Confirma que los avisos de la última llamada a
     * {@link #takeTriggeredAlerts()} ya se mostraron y los borra.
     *
     * <p>Si el borrado falla, el aviso se queda en la lista para reintentarlo
     * en la próxima confirmación: no se pierde. Si ya no existía (el usuario
     * lo borró antes), también se suelta.</p>
     *
     * @return número de avisos borrados de la base
     */
    public int confirmTriggeredAlerts() {
        repository.acquireReader();
        try {
            int removed = 0;
            java.util.Iterator<Repository.Alert> iterator = pending.iterator();
            while (iterator.hasNext()) {
                Repository.Alert alert = iterator.next();
                try {
                    int rows = db().delete("alerts", "_id=?",
                            new String[]{String.valueOf(alert.id)});
                    removed += rows;
                    iterator.remove();
                } catch (RuntimeException error) {
                    AppLog.log("DB", "confirmTriggeredAlerts falló: " + error);
                    // se queda pendiente para el siguiente intento
                }
            }
            return removed;
        } finally {
            repository.releaseReader();
        }
    }

    public boolean isFavorite(String itemId, String market, int quality) {
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT 1 FROM favorites WHERE item_id=? AND market=?"
                            + " AND quality=? LIMIT 1",
                    new String[]{itemId, market,
                            String.valueOf(clampQuality(quality))});
            return c.moveToFirst();
        } catch (RuntimeException error) {
            return false;
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
    }

    public void setFavorite(String itemId, String market, int quality, boolean on) {
        if (itemId == null || market == null) {
            return;
        }
        repository.acquireReader();
        try {
            if (on) {
                ContentValues values = new ContentValues();
                values.put("item_id", itemId);
                values.put("market", market);
                values.put("quality", clampQuality(quality));
                values.put("added_at", System.currentTimeMillis());
                db().insertWithOnConflict("favorites", null, values,
                        SQLiteDatabase.CONFLICT_IGNORE);
            } else {
                db().delete("favorites", "item_id=? AND market=? AND quality=?",
                        new String[]{itemId, market,
                                String.valueOf(clampQuality(quality))});
            }
        } catch (RuntimeException error) {
            AppLog.log("DB", "setFavorite falló: " + error);
        } finally {
            repository.releaseReader();
        }
    }

    public void clearFavorites() {
        repository.acquireReader();
        try {
            db().delete("favorites", null, null);
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#clearFavorites", error);
            // nada
        } finally {
            repository.releaseReader();
        }
    }

    public int favoritesCount() {
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT COUNT(*) FROM favorites", null);
            return c.moveToFirst() ? c.getInt(0) : 0;
        } catch (RuntimeException error) {
            return 0;
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
    }

    /** Favoritos con nombre y datos del objeto, los más recientes primero. */
    public List<Repository.Favorite> favorites() {
        List<Repository.Favorite> out = new ArrayList<Repository.Favorite>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().rawQuery("SELECT f.item_id, f.market, f.quality, f.added_at,"
                    + " i.name, i.name_es, i.tier, i.enchant"
                    + " FROM favorites f LEFT JOIN items i ON i.item_id = f.item_id"
                    + " ORDER BY f.added_at DESC", null);
            while (c.moveToNext()) {
                Repository.Favorite favorite = new Repository.Favorite();
                favorite.itemId = c.getString(0);
                favorite.market = c.getString(1);
                favorite.quality = c.getInt(2);
                favorite.addedAt = c.getLong(3);
                favorite.name = c.getString(4);
                favorite.nameEs = c.getString(5);
                favorite.tier = c.getInt(6);
                favorite.enchant = c.getInt(7);
                out.add(favorite);
            }
        } catch (RuntimeException error) {
            AppLog.failure("Repository", "Repository#favorites", error);
            // lista vacía
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }
}
