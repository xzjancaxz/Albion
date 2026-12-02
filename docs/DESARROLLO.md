# Desarrollo

Notas para compilar, probar y publicar Albion Trading. El código está en la raíz del
repositorio (no en el layout por defecto de Gradle): `src/`, `tests/`, `res/`, `assets/`,
`app/` y `AndroidManifest.xml`.

## Cadena de compilación

```
bash gradle.sh         # APK de release firmado en dist/
bash test.sh           # compila tests/ y ejecuta la batería de comprobaciones
bash build.sh          # compile.sh + test.sh + APK delegado en gradle.sh
bash compile.sh        # Gradle, con 0 avisos obligatorios
```

El número de comprobaciones no se fija aquí: lo imprime `bash test.sh` y
`CHANGELOG.md` lo registra al publicar.

- `compile.sh` — **Gradle** (`:app:gateCompile`): compila Java + Kotlin con los recursos
  fusionados. La puerta de **0 avisos** es `-Xlint:all -Werror` en `compileReleaseJavaWithJavac`;
  cualquier aviso falla.
- `test.sh` — **Gradle** (`:app:gateTest`): compila `tests/` contra las clases de la variante
  release y ejecuta `TestMain` en la JVM. Sin JUnit ni emulador.
- `build.sh` — `compile.sh` → `test.sh` → `gradle.sh`. Si las pruebas fallan, no se firma nada.
  El APK lo produce `gradle.sh`; la cadena manual ya no puede generar un APK funcional desde que
  la app usa AndroidX (le falta `androidx/recyclerview/R$attr`, que solo fusiona Gradle).
- `gradle.sh` — `assembleRelease`/`assembleDebug` (R8); el release se firma con `sign_apk.sh` y
  el debug conserva la firma de Gradle con la clave de debug. La versión
  tiene una sola fuente: `VERSION_NAME`/`VERSION_CODE` del entorno, si no el tag `vX.Y.Z`
  más reciente y, si no hay tag, los valores de `app/build.gradle`. Esos valores se copian a
  `app/build.gradle` antes de compilar.
- `test.sh --reuse` se acepta por compatibilidad; Gradle ya recompila solo lo que cambia.
  Ya no hay `out/` ni `gen/`: las clases viven en `app/build/intermediates/`.

Requiere la plataforma **Android 36** (`$HOME/android-sdk/platforms/android-36/android.jar`),
OpenJDK 21, `gradle` y `aapt` en el SDK. `compileSdk 36` es obligatorio: no hay fallback a otra
plataforma ni a un `android.jar` suelto; si falta la plataforma, Gradle falla. `libs/` es el
classpath del camino manual: los AAR/JAR resueltos por Gradle (`releaseRuntimeClasspath`)
extraídos a `libs/`, con una sola versión de cada artefacto (core 1.18.0, activity 1.13.0,
fragment 1.9.1, recyclerview 1.4.0 y sus transitivas).
`dist/` no se vacía en cada compilación: los APK de versiones anteriores se conservan.

`compileSdk` y `targetSdk` son **36** (Android 16) y `minSdk` 26. El dibujo borde a borde y el
predictive back se aplican desde `BaseActivity`, así que el mismo código cubre Android 14 y 15/16.

### Onboarding

- `OnboardingActivity` se muestra solo en instalación nueva (si existe `last_seen_version`, se salta en actualizaciones). Idioma primero, permisos y consejos de swipe en una sola pantalla.

### Material 3 y diseño adaptativo

- `BaseActivity` es `AppCompatActivity` y el tema es `Theme.Material3.Dark.NoActionBar`.
  Las pantallas usan `MaterialCardView`, `MaterialButton`, `MaterialSwitch`, `Chip` y
  `BottomNavigationView`; los diálogos, `MaterialAlertDialogBuilder`.
- `WindowSize` clasifica la ventana en compacto/medio/expandido (600/840dp). En ancho
  se centra el contenido, los KPI van en una fila y Ajustes en dos columnas.
- `AdaptivePanes` convierte Mercado y Catálogo en dos paneles (filtros + resultados)
  cuando la ventana es expandida.

La compilación de la app y de las pruebas es **Gradle**. El motivo es Material 3: los recursos del
tema y de los componentes vienen de AAR y no se pueden fusionar con el `aapt` v1 manual. Por eso
`compile.sh` y `test.sh` son envoltorios de `:app:gateCompile` y `:app:gateTest`.

## Restricciones del compilador

- **Sin lambdas ni referencias a métodos en Java** (`x -> ...`, `Foo::bar`): es una regla del
  proyecto (estilo explícito con clases anónimas), no una limitación del compilador. Gradle
  compila con `sourceCompatibility`/`targetCompatibility` 1.8.
- `minSdkVersion 26`: cualquier API de SDK 28+ va con `Build.VERSION.SDK_INT >= ...` y un
  fallback limpio.
- `abortOnError true` en lint: no se desactiva, no se añaden `@SuppressWarnings`.
- Nada de SQLite ni red en el hilo principal: `DataThread` y comprobaciones de `isAdded()`,
  `getActivity() != null` y `!isDestroyed()`.

## Firma

Una sola clave, `keystore.jks` (no versionada, junto con `.kspass` y `.keypass`).

- `sign_apk.sh` es el único punto de firma: lo usan `gradle.sh` y el workflow de CI, así que el
  APK publicado por un tag es el mismo que produce la compilación local.
- Todos los APK publicados hasta la 8.47.0 llevan un único firmante; la rotación v3 nunca llegó a
  aplicarse y se retiró del código.
- En CI bastan los secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` y `KEY_PASSWORD`.

## CI

`.github/workflows/release.yml` se dispara **solo al subir un tag `vX.Y.Z`**: compila Kotlin,
ejecuta `test.sh`, compila y firma, y publica la Release con el APK. El `versionCode` sale del
tag (`9.0.0` → `90000`) y el cuerpo de la Release se toma de `assets/changelog.txt`; si el tag no
tiene entrada allí, el paso falla a propósito.

## Tests

`bash test.sh` cubre el protocolo Photon, los cálculos de impuestos, el catálogo, la escala
tipográfica, los idiomas (paridad ES/EN), el formato de `assets/changelog.txt`, el manifiesto y
las actualizaciones. Las pantallas se verifican a mano en el móvil.

Las migraciones de SQLite no se pueden probar en la JVM (`android.jar` son stubs), solo en un
dispositivo.

## Catálogo

`assets/items.txt` tiene 7 campos por línea:
`item_id|nombre|categoría|subcategoría|tier|encantamiento|mercadonegro`. 11.400 líneas, de las
que 164 son `SKIN_` (variantes cosméticas que `Db.importItems` descarta a propósito) → 11.236
objetos en pantalla. Se importa a `items` en el primer arranque si la tabla está vacía; va dentro
del APK, así que un cambio exige recompilar. El formato y los recuentos los vigila `bash test.sh`.

## Registro de cambios

Una línea por versión en `assets/changelog.txt`:
`versión|título|N:nuevo|M:mejorado|C:corregido`. La primera línea es la versión actual y la lee
el diálogo «Novedades». `CHANGELOG.md` es el registro largo del repositorio.
