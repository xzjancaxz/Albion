# Vistas propias declaradas por nombre en los layouts: R8 no puede saber que
# se instancian por reflexión desde el inflador.
-keep class com.dsh.albiontracker.ui.GoldChart { *; }
-keep class com.dsh.albiontracker.ui.pager.SwipePager { *; }
# Autopruebas: se llaman desde el cajón por clase directa, pero se conservan
# para que el informe siga funcionando tras ofuscar.
-keep class com.dsh.albiontracker.tests.SelfTest { *; }
# La app no usa reflexión sobre el resto de clases, pero se conservan los
# nombres de los modelos que se serializan a JSON con JSONObject.
-keepnames class com.dsh.albiontracker.data.Repository$*
