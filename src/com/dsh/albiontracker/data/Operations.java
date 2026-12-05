package com.dsh.albiontracker.data;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Reglas puras de la página Operaciones: filtros, métricas del día y orden.
 *
 * <p>No toca Android ni SQLite. La pantalla recibe las filas ya montadas por
 * {@link TradeRepository} y aquí solo se decide qué se enseña y qué suma cada
 * fila. Así el cálculo se puede probar sin emulador ni base de datos.</p>
 */
public final class Operations {

    /** Filtro "Todo". */
    public static final int FILTER_ALL = 0;
    /** Filtro "Compras" (compras directas). */
    public static final int FILTER_PURCHASES = 1;
    /** Filtro "Ventas" (ventas directas). */
    public static final int FILTER_SALES = 2;
    /** Filtro "Órdenes de compra". */
    public static final int FILTER_BUY_ORDERS = 3;
    /** Filtro "Órdenes de venta". */
    public static final int FILTER_SELL_ORDERS = 4;

    /** Orden de los filtros en la fila de chips. */
    public static final int[] FILTERS = {
            FILTER_ALL, FILTER_PURCHASES, FILTER_SALES, FILTER_BUY_ORDERS, FILTER_SELL_ORDERS
    };

    /** Posición de cada cifra dentro del array de {@link #metrics}. */
    public static final int METRIC_SPENT = 0;
    public static final int METRIC_EARNED = 1;
    public static final int METRIC_TAXES = 2;
    public static final int METRIC_LOSSES = 3;

    /** Rango de un solo día (1D). */
    public static final int RANGE_DAY = 1;
    /** Rango de los últimos siete días terminados en el día activo (7D). */
    public static final int RANGE_WEEK = 7;
    /** Rango de los últimos treinta y un días (31D). Se queda en 31. */
    public static final int RANGE_MONTH = 31;

    /** Tipos de cargo que son una pérdida y no un impuesto vivo. */
    private static final String[] LOSS_KINDS = {"loss", "cancel", "cancelled", "cancellation"};

    private Operations() {
    }

    /**
     * Filtra una lista ya ordenada sin cambiar su orden.
     *
     * @param operations filas de {@link Operation}; puede ser {@code null}
     * @param filter     uno de los {@code FILTER_*}
     * @return lista nueva (vacía si no hay coincidencias)
     */
    public static List<Operation> filter(List<Operation> operations, int filter) {
        List<Operation> out = new ArrayList<Operation>();
        if (operations == null || filter == FILTER_ALL) {
            if (operations != null) {
                out.addAll(operations);
            }
            return out;
        }
        String wanted = kindOfFilter(filter);
        if (wanted == null) {
            return out;
        }
        for (int i = 0; i < operations.size(); i++) {
            Operation operation = operations.get(i);
            if (operation != null && wanted.equals(operation.kind)) {
                out.add(operation);
            }
        }
        return out;
    }

    /**
     * Cuántas filas quedarían con un filtro: es el número de los chips
     * («Todo 12», «Compras 2») y se calcula sobre la lista ya cargada, sin
     * volver a consultar la base de datos.
     *
     * <p>A diferencia de {@link #filter}, las filas nulas no se cuentan.</p>
     */
    public static int count(List<Operation> operations, int filter) {
        if (operations == null) {
            return 0;
        }
        String wanted = filter == FILTER_ALL ? null : kindOfFilter(filter);
        if (filter != FILTER_ALL && wanted == null) {
            return 0;
        }
        int out = 0;
        for (int i = 0; i < operations.size(); i++) {
            Operation operation = operations.get(i);
            if (operation == null) {
                continue;
            }
            if (wanted == null || wanted.equals(operation.kind)) {
                out++;
            }
        }
        return out;
    }

    /**
     * Métricas de un día: gastado, ingresos, impuestos y pérdidas.
     *
     * <p>El día se delimita por marcas temporales {@code [start, end)} para no
     * depender de restar 24 horas (los cambios de horario tienen días de 23 y
     * 25). Una orden de venta suma como ingreso solo lo ya vendido; su valor
     * aún en venta no cuenta hasta que se vende.</p>
     *
     * @return array de cuatro cifras en el orden de los {@code METRIC_*}
     */
    public static long[] metrics(List<Operation> operations, long dayStart, long dayEnd) {
        long[] out = new long[4];
        if (operations == null || dayEnd <= dayStart) {
            return out;
        }
        for (int i = 0; i < operations.size(); i++) {
            Operation operation = operations.get(i);
            if (operation == null || operation.at < dayStart || operation.at >= dayEnd) {
                continue;
            }
            addMetrics(out, operation);
        }
        return out;
    }

    /** Suma una fila a las cuatro cifras; separado para poder probarlo. */
    static void addMetrics(long[] out, Operation operation) {
        if (isSpentKind(operation)) {
            out[METRIC_SPENT] += operation.total;
        } else if (Operation.KIND_SALE.equals(operation.kind)) {
            out[METRIC_EARNED] += operation.total;
        } else if (Operation.KIND_SELL_ORDER.equals(operation.kind)) {
            out[METRIC_EARNED] += safeProduct(operation.unitPrice, operation.filled);
        }
        out[METRIC_TAXES] += operation.tax;
        out[METRIC_LOSSES] += operation.lost;
    }

    /** Multiplicación monetaria con tope en vez de desbordamiento negativo. */
    private static long safeProduct(long unit, int quantity) {
        if (unit <= 0L || quantity <= 0) {
            return 0L;
        }
        if (unit > Long.MAX_VALUE / quantity) {
            return Long.MAX_VALUE;
        }
        return unit * (long) quantity;
    }

    /**
     * Normaliza el rango de la cabecera a uno de los tres válidos.
     *
     * <p>Cualquier valor raro cae en 1D; 7D y 31D se conservan tal cual (31 se
     * queda en 31, no se convierte en un mes de calendario).</p>
     */
    public static int normalizeRange(int days) {
        if (days == RANGE_WEEK) {
            return RANGE_WEEK;
        }
        if (days == RANGE_MONTH) {
            return RANGE_MONTH;
        }
        return RANGE_DAY;
    }

    /**
     * Primer día de la ventana que termina en {@code dayStart}.
     *
     * <p>Se resta con {@link Calendar} para respetar los cambios de horario:
     * una ventana de 7 días puede abarcar un día de 23 o 25 horas y aun así
     * empezar a medianoche local.</p>
     */
    public static long rangeStart(long dayStart, int days) {
        int span = normalizeRange(days);
        if (span == RANGE_DAY) {
            return dayStart;
        }
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(dayStart);
        calendar.add(Calendar.DAY_OF_YEAR, -(span - 1));
        return calendar.getTimeInMillis();
    }

    /**
     * Filas dentro de {@code [rangeStart, rangeEnd)}, conservando el orden.
     *
     * <p>Es el filtro de fecha de la lista: los chips y el orden se aplican
     * después, en memoria, sobre la lista que ya está cargada.</p>
     */
    public static List<Operation> inRange(List<Operation> operations,
                                          long rangeStart, long rangeEnd) {
        List<Operation> out = new ArrayList<Operation>();
        if (operations == null || rangeEnd <= rangeStart) {
            return out;
        }
        for (int i = 0; i < operations.size(); i++) {
            Operation operation = operations.get(i);
            if (operation != null && operation.at >= rangeStart
                    && operation.at < rangeEnd) {
                out.add(operation);
            }
        }
        return out;
    }

    /**
     * Métricas acumuladas de la ventana que termina en {@code dayEnd}.
     *
     * @param dayStart inicio del día activo (medianoche local)
     * @param dayEnd   medianoche siguiente al día activo
     * @param days     1, 7 o 31
     */
    public static long[] rangeMetrics(List<Operation> operations, long dayStart,
                                      long dayEnd, int days) {
        return metrics(operations, rangeStart(dayStart, days), dayEnd);
    }

    /** True si el tipo de la fila es dinero que sale del bolsillo. */
    private static boolean isSpentKind(Operation operation) {
        return Operation.KIND_PURCHASE.equals(operation.kind)
                || Operation.KIND_BUY_ORDER.equals(operation.kind);
    }

    /** Ordena de la operación más reciente a la más antigua (estable). */
    public static void sortNewestFirst(List<Operation> operations) {
        if (operations == null) {
            return;
        }
        Collections.sort(operations, new Comparator<Operation>() {
            @Override
            public int compare(Operation left, Operation right) {
                if (left == null) {
                    return right == null ? 0 : 1;
                }
                if (right == null) {
                    return -1;
                }
                if (left.at != right.at) {
                    return left.at > right.at ? -1 : 1;
                }
                if (left.id != right.id) {
                    return left.id > right.id ? -1 : 1;
                }
                return 0;
            }
        });
    }

    /** Tipo de operación de un filtro, o {@code null} si no filtra por tipo. */
    private static String kindOfFilter(int filter) {
        switch (filter) {
            case FILTER_PURCHASES:
                return Operation.KIND_PURCHASE;
            case FILTER_SALES:
                return Operation.KIND_SALE;
            case FILTER_BUY_ORDERS:
                return Operation.KIND_BUY_ORDER;
            case FILTER_SELL_ORDERS:
                return Operation.KIND_SELL_ORDER;
            default:
                return null;
        }
    }

    /** True si el motivo de un cargo es una pérdida (cancelación). */
    public static boolean isLossKind(String kind) {
        if (kind == null) {
            return false;
        }
        for (int i = 0; i < LOSS_KINDS.length; i++) {
            if (LOSS_KINDS[i].equals(kind)) {
                return true;
            }
        }
        return false;
    }
}
