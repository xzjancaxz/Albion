package com.dsh.albiontracker.tests;

/**
 * Punto de entrada de la batería de pruebas automáticas.
 *
 * <p>Se ejecuta desde {@code test.sh} (y {@code build.sh} lo llama antes de
 * firmar), dentro de la tarea Gradle {@code :app:gateTest}. Sin JUnit ni
 * emulador: solo la JVM y las clases de la variante release.</p>
 */
public final class TestMain {

    private TestMain() {
    }

    public static void main(String[] args) {
        System.out.println("[tests] Albion Trading — comprobaciones automáticas");
        try {
            ParseSilverTest.run();
            PcapFramingTest.run();
            PhotonDecodeTest.run();
            Protocol18Test.run();
            MapIndexTest.run();
            SessionRecordTest.run();
            CaptureTest.run();
            ActivityEventsTest.run();
            MailTradesTest.run();
            CaptureOperationsTest.run();
            ActivitySessionTest.run();
            ItemFactsTest.run();
            ItemRowsTest.run();
            ItemModelTest.run();
            ShopOrderTest.run();
            ItemIndexTest.run();
            TypographyTest.run();
            TreePickerLayoutTest.run();
            QualityTest.run();
            TaxTest.run();
            SettingsDayTest.run();
            OperationsTest.run();
            OperationsUxTest.run();
            WarehouseTest.run();
            OrdersTest.run();
            ManualPurchaseTest.run();
            MockupPhaseCTest.run();
            MockupPhaseDTest.run();
            MockupPhaseETest.run();
            UploadsLogTest.run();
            AlertRepositoryTest.run();
            ReaderGateTest.run();
            LegacyV1ExportTest.run();
            SyncWindowTest.run();
            CatalogTest.run();
            I18nTest.run();
            ChangelogTest.run();
            ManifestTest.run();
            ModernizationTest.run();
            SettingsMockupTest.run();
            AdaptiveLayoutTest.run();
            UpdateCheckerTest.run();
            UpdateBannerTest.run();
            DropdownFitTest.run();
            DesignRound2Test.run();
            ServerDataTest.run();
            ArchitectureTest.run();
        } catch (Exception failure) {
            System.out.println();
            System.out.println("[tests] ERROR: " + failure);
            failure.printStackTrace(System.out);
            System.exit(2);
        }
        System.exit(Check.summary() == 0 ? 0 : 1);
    }
}
