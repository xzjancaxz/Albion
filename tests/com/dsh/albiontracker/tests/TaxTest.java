package com.dsh.albiontracker.tests;

import com.dsh.albiontracker.data.Tax;

/**
 * Impuestos y utilidad ({@link Tax}).
 *
 * <p>Es la cuenta que decide el beneficio que muestra la calculadora y las
 * oportunidades: si el redondeo o la escala de puntos base se descuadra, el
 * usuario ve un beneficio falso. Todo va en {@code long} (plata entera), con
 * redondeo half-up.</p>
 *
 * <p>Las constantes reales del juego son 4 % con premium, 8 % sin premium y
 * 2,5 % de recargo por orden de venta, en puntos base (10000 = 100 %).</p>
 */
final class TaxTest {

    private TaxTest() {
    }

    static void run() {
        Check.group("Impuestos (Tax)");

        // --- withTax: coste de compra con recargo ------------------------
        Check.eqNum("withTax(0, 4%) = 0", 0L, Tax.withTax(0L, Tax.SALE_TAX_PREMIUM_BP));
        Check.eqNum("withTax(100, 4%) = 104", 104L, Tax.withTax(100L, Tax.SALE_TAX_PREMIUM_BP));
        Check.eqNum("withTax(100, 0%) = 100", 100L, Tax.withTax(100L, Tax.DIRECT_TAX_BP));
        Check.eqNum("withTax(1000, 2,5%) = 1025", 1025L, Tax.withTax(1000L, Tax.ORDER_TAX_BP));
        // 1 * 10400 = 10400 + 5000 = 15400 / 10000 = 1 (half-up no llega a 2)
        Check.eqNum("withTax(1, 4%) = 1", 1L, Tax.withTax(1L, Tax.SALE_TAX_PREMIUM_BP));
        // 6 * 10800 = 64800 + 5000 = 69800 / 10000 = 6 (redondeo hacia abajo)
        Check.eqNum("withTax(6, 8%) = 6", 6L, Tax.withTax(6L, Tax.SALE_TAX_FREE_BP));
        // 7 * 10800 = 75600 + 5000 = 80600 / 10000 = 8 (aquí sí sube)
        Check.eqNum("withTax(7, 8%) = 8", 8L, Tax.withTax(7L, Tax.SALE_TAX_FREE_BP));

        // --- cleanReturn: lo que queda tras vender -----------------------
        Check.eqNum("cleanReturn(0, 4%) = 0", 0L, Tax.cleanReturn(0L, Tax.SALE_TAX_PREMIUM_BP));
        Check.eqNum("cleanReturn(100, 4%) = 96", 96L,
                Tax.cleanReturn(100L, Tax.SALE_TAX_PREMIUM_BP));
        Check.eqNum("cleanReturn(100, 8%) = 92", 92L,
                Tax.cleanReturn(100L, Tax.SALE_TAX_FREE_BP));
        Check.eqNum("cleanReturn(1000, 0%) = 1000", 1000L,
                Tax.cleanReturn(1000L, Tax.DIRECT_TAX_BP));
        Check.eqNum("cleanReturn(100, 100%) = 0", 0L, Tax.cleanReturn(100L, 10000));

        // --- unitProfit: venta limpia menos coste ------------------------
        Check.eqNum("unitProfit(120, 4%, coste 104) = 11", 11L,
                Tax.unitProfit(120L, Tax.SALE_TAX_PREMIUM_BP, 104L));
        Check.eqNum("unitProfit empata a cero", 0L,
                Tax.unitProfit(100L, Tax.DIRECT_TAX_BP, 100L));
        Check.eqNum("unitProfit negativo (pérdida)", -10L,
                Tax.unitProfit(100L, Tax.SALE_TAX_PREMIUM_BP, 106L));

        // --- Total de un lote: la multiplicación es del llamante ----------
        // 10 unidades a 120 con 4 %: 10 * cleanReturn(120, 4%) = 10 * 115
        long perUnit = Tax.cleanReturn(120L, Tax.SALE_TAX_PREMIUM_BP);
        Check.eqNum("lote de 10 con 4%", 1150L, perUnit * 10L);

        // --- Errores de entrada ------------------------------------------
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                Tax.withTax(-1L, Tax.SALE_TAX_PREMIUM_BP);
            }
        }), "withTax rechaza base negativa");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                Tax.withTax(100L, -1);
            }
        }), "withTax rechaza impuesto negativo");
        // Límites de withTax: 100 % (10000 bp) es válido; por encima, no.
        Check.eqNum("withTax(100, 100%) = 200", 200L, Tax.withTax(100L, 10000));
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                Tax.withTax(100L, 10001);
            }
        }), "withTax rechaza impuesto > 100%");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                Tax.withTax(Long.MAX_VALUE, Tax.DIRECT_TAX_BP);
            }
        }), "withTax rechaza el desbordamiento de plata");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                Tax.cleanReturn(100L, 10001);
            }
        }), "cleanReturn rechaza impuesto > 100%");
        // cleanReturn comparte la guarda de withTax: un precio enorme no debe
        // desbordar a negativo (se guardaba como beneficio falso); lanza.
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                Tax.cleanReturn(Long.MAX_VALUE, Tax.SALE_TAX_PREMIUM_BP);
            }
        }), "cleanReturn rechaza el desbordamiento de plata");
        Check.ok(falla(new Runnable() {
            @Override
            public void run() {
                Tax.unitProfit(100L, 0, -5L);
            }
        }), "unitProfit rechaza coste negativo");

        // --- Importes grandes: no se desborda a negativo ------------------
        long big = 1000000000L; // mil millones de plata
        Check.ok(Tax.withTax(big, Tax.SALE_TAX_FREE_BP) > big,
                "withTax no desborda con mil millones");
        Check.ok(Tax.cleanReturn(big, Tax.SALE_TAX_FREE_BP) > 0L,
                "cleanReturn con mil millones sigue positivo");
    }

    /** True si el bloque lanza {@link IllegalArgumentException}. */
    private static boolean falla(Runnable block) {
        try {
            block.run();
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }
}
