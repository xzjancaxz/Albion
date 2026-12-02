package com.dsh.albiontracker.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.dsh.albiontracker.AppLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Sesiones de captura (pestaña Captura): resumen, detalle y cierre.
 *
 * <p>La captura escribe desde un servicio en primer plano y tiene su propia
 * regla: solo hay una sesión «en curso» a la vez y las huérfanas se cierran
 * con su hora de inicio al abrir la siguiente. Aislarla deja ese invariante
 * (y sus transacciones) en un archivo corto, sin el resto de la base al
 * lado.</p>
 */
final class CaptureRepository {

    /** Fachada dueña de la conexión; aquí nunca se guarda una base propia. */
    private final Repository repository;

    CaptureRepository(Repository repository) {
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

    // ------------------------------------------------------------------
    // Sesiones de captura (pestaña Captura)
    // ------------------------------------------------------------------
    private static final String[] CAPTURE_SESSION_COLS = {
            "_id", "started_at", "ended_at", "offers", "items", "cities", "trades"};

    private static final String[] CAPTURE_ITEM_COLS = {
            "_id", "session_id", "item_id", "item_name", "city", "offers",
            "min_price", "max_price", "last_price"};

    /**
     * Abre una sesión de captura y devuelve su id.
     *
     * <p>Si alguna sesión quedó sin cerrar (el proceso murió sin detener la
     * captura), se cierra antes con su propia hora de inicio: no se sabe
     * cuándo acabó de verdad y poner la hora actual inventaría una duración de
     * días. Cerrar aquí es lo que garantiza que solo haya una sesión «en
     * curso» a la vez.</p>
     */
    public long beginCaptureSession() {
        repository.acquireReader();
        try {
            SQLiteDatabase db = db();
            long now = System.currentTimeMillis();
            db.beginTransaction();
            try {
                closeOrphanSessions(db);
                ContentValues values = new ContentValues();
                values.put("started_at", now);
                values.put("ended_at", 0L);
                long id = db.insertOrThrow(Db.T_CAPTURE_SESSIONS, null, values);
                db.setTransactionSuccessful();
                return id;
            } finally {
                db.endTransaction();
            }
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Cierra las sesiones que quedaron abiertas por su propia hora de inicio.
     *
     * <p>No se puede copiar columna a columna con {@code ContentValues}, así
     * que se hace con SQL directo. Se cuentan antes para dejar el aviso en el
     * registro: una sesión huérfana significa que el proceso murió capturando.</p>
     */
    private int closeOrphanSessions(SQLiteDatabase db) {
        Cursor c = null;
        int pending = 0;
        try {
            c = db.rawQuery("SELECT COUNT(*) FROM " + Db.T_CAPTURE_SESSIONS
                    + " WHERE ended_at = 0", null);
            if (c.moveToFirst()) {
                pending = c.getInt(0);
            }
        } finally {
            Repository.closeQuietly(c);
        }
        if (pending > 0) {
            db.execSQL("UPDATE " + Db.T_CAPTURE_SESSIONS
                    + " SET ended_at = started_at WHERE ended_at = 0");
            AppLog.log("Captura", "sesiones sin cerrar cerradas: " + pending);
        }
        return pending;
    }

    /**
     * Guarda el resumen y el detalle de una sesión de captura.
     *
     * <p>Se reescribe el detalle entero (borrar + insertar en la misma
     * transacción) porque el acumulador en memoria guarda el total de la
     * sesión: así volcar dos veces el mismo minuto no suma las ofertas dos
     * veces. Solo se actualiza mientras la sesión sigue abierta
     * ({@code ended_at = 0}); al cerrarla, un volcado tardío ya no la toca.</p>
     *
     * @param rows detalle agregado por objeto + ciudad (puede venir vacío)
     */
    public void saveCaptureSession(long sessionId, int offers, int items, int cities,
                                   int trades, List<CaptureSessionItem> rows) {
        if (sessionId <= 0L) {
            throw new IllegalArgumentException("sessionId <= 0: " + sessionId);
        }
        repository.acquireReader();
        try {
            SQLiteDatabase db = db();
            db.beginTransaction();
            try {
                ContentValues summary = new ContentValues();
                summary.put("offers", Math.max(0, offers));
                summary.put("items", Math.max(0, items));
                summary.put("cities", Math.max(0, cities));
                summary.put("trades", Math.max(0, trades));
                int updated = db.update(Db.T_CAPTURE_SESSIONS, summary,
                        "_id = ? AND ended_at = 0", Repository.idArgs(sessionId));
                if (updated <= 0) {
                    // La sesión ya se cerró (o no existe): un volcado tardío no
                    // debe borrar su detalle, o la sesión cerrada se queda sin
                    // filas y el resumen y el detalle dejan de cuadrar.
                    return;
                }
                db.delete(Db.T_CAPTURE_ITEMS, "session_id = ?", Repository.idArgs(sessionId));
                if (rows != null) {
                    for (int i = 0; i < rows.size(); i++) {
                        CaptureSessionItem row = rows.get(i);
                        if (row == null || row.itemId().length() == 0 || row.city().length() == 0) {
                            continue;
                        }
                        ContentValues values = new ContentValues();
                        values.put("session_id", sessionId);
                        values.put("item_id", row.itemId());
                        values.put("item_name", row.itemName());
                        values.put("city", row.city());
                        values.put("offers", row.offers());
                        values.put("min_price", row.minPrice());
                        values.put("max_price", row.maxPrice());
                        values.put("last_price", row.lastPrice());
                        db.insertOrThrow(Db.T_CAPTURE_ITEMS, null, values);
                    }
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } finally {
            repository.releaseReader();
        }
    }

    /** Cierra la sesión: deja de estar «en curso» con la hora actual. */
    public void endCaptureSession(long sessionId) {
        if (sessionId <= 0L) {
            return; // no había sesión abierta: nada que cerrar
        }
        repository.acquireReader();
        try {
            ContentValues values = new ContentValues();
            values.put("ended_at", System.currentTimeMillis());
            db().update(Db.T_CAPTURE_SESSIONS, values, "_id = ? AND ended_at = 0",
                    Repository.idArgs(sessionId));
        } finally {
            repository.releaseReader();
        }
    }

    /**
     * Sesiones de captura, de la más reciente a la más antigua.
     *
     * @param limit máximo de filas; {@code <= 0} sin límite
     */
    public List<CaptureSession> captureSessions(int limit) {
        String orderBy = "started_at DESC, _id DESC";
        if (limit > 0) {
            orderBy = orderBy + " LIMIT " + limit;
        }
        List<CaptureSession> out = new ArrayList<CaptureSession>();
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().query(Db.T_CAPTURE_SESSIONS, CAPTURE_SESSION_COLS, null, null,
                    null, null, orderBy);
            while (c.moveToNext()) {
                out.add(readCaptureSession(c));
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    /** Detalle agregado de una sesión, por objeto y ciudad. */
    public List<CaptureSessionItem> captureSessionItems(long sessionId) {
        List<CaptureSessionItem> out = new ArrayList<CaptureSessionItem>();
        if (sessionId <= 0L) {
            return out;
        }
        repository.acquireReader();
        Cursor c = null;
        try {
            c = db().query(Db.T_CAPTURE_ITEMS, CAPTURE_ITEM_COLS, "session_id = ?",
                    Repository.idArgs(sessionId), null, null,
                    "item_name COLLATE NOCASE, city COLLATE NOCASE");
            while (c.moveToNext()) {
                out.add(readCaptureSessionItem(c));
            }
        } finally {
            Repository.closeQuietly(c);
            repository.releaseReader();
        }
        return out;
    }

    private static CaptureSession readCaptureSession(Cursor c) {
        return new CaptureSession(
                c.getLong(0),  // _id
                c.getLong(1),  // started_at
                c.getLong(2),  // ended_at
                c.getInt(3),   // offers
                c.getInt(4),   // items
                c.getInt(5),   // cities
                c.getInt(6));  // trades
    }

    private static CaptureSessionItem readCaptureSessionItem(Cursor c) {
        return new CaptureSessionItem(
                c.getLong(1),   // session_id
                c.getString(2), // item_id
                c.getString(3), // item_name
                c.getString(4), // city
                c.getInt(5),    // offers
                c.getLong(6),   // min_price
                c.getLong(7),   // max_price
                c.getLong(8));  // last_price
    }
}
