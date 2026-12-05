package com.dsh.albiontracker.data;

/**
 * Aritmética y validaciones de la edición de una operación manual (fase D).
 *
 * <p>La pantalla de edición y el repositorio tienen que aceptar exactamente los
 * mismos valores y aplicar el mismo coste al Almacén. Esta clase reúne esas
 * reglas sin depender de Android, para probarlas en la JVM: cantidad y precio
 * positivos, total de la operación, coste con el 2,5 % de la compra directa y
 * la resta de las unidades antiguas del stock.</p>
 *
 * <p>La suma al Almacén la sigue haciendo {@code TradeRepository.addToStock}
 * con la misma fusión de siempre; aquí solo se decide <b>cuánto</b> hay que
 * restar y con qué coste entra la compra nueva.</p>
 */
public final class ManualOperationEdit {

    /**
     * Mensaje de la resta imposible: la compra antigua ya no tiene todas sus
     * unidades en el Almacén porque se vendieron. El repositorio lanza esta
     * excepción antes de tocar nada (la transacción hace rollback).
     */
    public static final String INSUFFICIENT_STOCK =
            "No hay unidades suficientes en el Almacén: ya se vendieron";

    private ManualOperationEdit() {
    }

    /** Una cantidad editable es un entero mayor que 0. */
    public static boolean validQuantity(int quantity) {
        return quantity > 0;
    }

    /** Un precio unitario editable es un importe mayor que 0. */
    public static boolean validPrice(long unitPrice) {
        return unitPrice > 0L;
    }

    /**
     * Importe bruto de la operación ({@code precio × cantidad}).
     *
     * <p>Se satura en {@link Long#MAX_VALUE} en vez de desbordar a negativo,
     * igual que {@link Operation}; un formulario no debe enseñar un total
     * imposible.</p>
     */
    public static long total(long unitPrice, int quantity) {
        if (unitPrice <= 0L || quantity <= 0) {
            return 0L;
        }
        if (unitPrice > Long.MAX_VALUE / (long) quantity) {
            return Long.MAX_VALUE;
        }
        return unitPrice * (long) quantity;
    }

    /**
     * Coste unitario con el que la compra entra en el Almacén: el mismo 2,5 %
     * que aplica la compra directa ({@link ManualPurchase#priceWithTax()}).
     *
     * @throws IllegalArgumentException si el precio no cabe en el cálculo
     */
    public static long stockPriceWithTax(long unitPrice) {
        return Tax.withTax(unitPrice, Tax.ORDER_TAX_BP);
    }

    /**
     * Unidades que quedan en una fila del Almacén tras restar la contribución
     * antigua de la compra.
     *
     * @param available unidades que hay ahora en la fila
     * @param remove    unidades que aportó la compra que se edita
     * @return {@code available - remove}
     * @throws IllegalArgumentException si la compra ya no tiene todas sus
     *         unidades (se vendieron) o los valores no son válidos
     */
    public static int remainingAfterRemoving(int available, int remove) {
        if (remove < 0) {
            throw new IllegalArgumentException("remove < 0: " + remove);
        }
        if (available < remove) {
            throw new IllegalArgumentException(INSUFFICIENT_STOCK);
        }
        return available - remove;
    }

    /**
     * Beneficio de una venta directa recalculado tras editar precio o
     * cantidad, conservando el coste unitario implícito de la fila antigua.
     *
     * <p>La tabla {@code sales} no guarda un importe de impuesto aparte: el
     * impuesto que enseña Operaciones se deriva del precio, la cantidad y
     * {@code tax_bp} al leer la fila. Lo que sí guarda es
     * {@code net_profit}, y si no se ajustara al editar, los resúmenes de
     * Inicio seguirían con el beneficio viejo. El coste unitario se recupera
     * del beneficio anterior: {@code coste = (neto × cantidad) - beneficio}.
     * Si la fila no trae {@code tax_bp} (las antiguas valen -1) o las cuentas
     * desbordan, se conserva el beneficio anterior.</p>
     *
     * @param oldNetProfit beneficio total guardado antes de editar
     * @param oldQuantity  cantidad anterior (mayor que 0)
     * @param oldUnitPrice precio anterior
     * @param newUnitPrice precio nuevo
     * @param newQuantity  cantidad nueva
     * @param taxBp        impuesto de la fila (se mantiene el mismo)
     * @return el beneficio total recalculado
     */
    public static long saleNetProfit(long oldNetProfit, int oldQuantity,
                                     long oldUnitPrice, long newUnitPrice,
                                     int newQuantity, int taxBp) {
        if (oldQuantity < 1 || newQuantity < 1 || taxBp <= 0 || taxBp > 10_000) {
            return oldNetProfit;
        }
        try {
            long oldNetRevenue = multiply(Tax.cleanReturn(oldUnitPrice, taxBp),
                    oldQuantity);
            long costTotal = Math.subtractExact(oldNetRevenue, oldNetProfit);
            long unitCost = divideRound(costTotal, oldQuantity);
            long newNetRevenue = multiply(Tax.cleanReturn(newUnitPrice, taxBp),
                    newQuantity);
            return Math.subtractExact(newNetRevenue, multiply(unitCost, newQuantity));
        } catch (ArithmeticException overflow) {
            return oldNetProfit;
        } catch (IllegalArgumentException invalid) {
            return oldNetProfit;
        }
    }

    /** Multiplicación exacta; si desborda, la excepción la trata el llamador. */
    private static long multiply(long value, int quantity) {
        return Math.multiplyExact(value, (long) quantity);
    }

    /** División entera con redondeo al más cercano (mitad hacia arriba). */
    private static long divideRound(long value, int divisor) {
        if (divisor <= 0) {
            return value;
        }
        long half = divisor / 2L;
        if (value >= 0L) {
            return (value + half) / divisor;
        }
        return -((-value + half) / divisor);
    }
}
