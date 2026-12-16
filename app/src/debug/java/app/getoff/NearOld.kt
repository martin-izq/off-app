package app.getoff

import android.Manifest
import android.os.Build

/** Solo en la versión de prueba: habilita la conexión cercana en Android 9 o menos, para medir con un celu viejo. */
internal val NEAR_OLD_PERMISSIONS: Array<String> =
    if (Build.VERSION.SDK_INT <= 28) arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION) else emptyArray()
