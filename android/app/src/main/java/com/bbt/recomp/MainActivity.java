package com.bbt.recomp;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.provider.Settings;
import android.widget.TextView;
import java.io.File;

/** Comprueba el permiso de archivos y que el juego esté en Almacenamiento interno/BBT. */
public class MainActivity extends Activity {
    static File gameDir() {
        return new File(Environment.getExternalStorageDirectory(), "BBT");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!Environment.isExternalStorageManager()) {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        if (!new File(gameDir(), "default.xex").exists()) {
            TextView t = new TextView(this);
            t.setPadding(48, 48, 48, 48);
            t.setTextSize(18);
            t.setText("Copia los archivos del juego (default.xex y GameData) a:\n\n" + gameDir()
                    + "\n\nLuego vuelve a abrir la app.");
            setContentView(t);
            return;
        }
        startActivity(new Intent(this, GameActivity.class));
        finish();
    }
}
