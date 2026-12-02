package com.bbt.recomp;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Environment;
import android.provider.Settings;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;

/** Pantalla de inicio: comprueba el permiso y los archivos del juego, y ofrece Jugar y Ajustes. */
public class MainActivity extends Activity {
    static final String PREFS = "bbt";
    // Acceso directo "Ajustes" (mantener pulsado el icono de la app).
    static final String ACCION_AJUSTES = "com.bbt.recomp.AJUSTES";
    // Posición = código de idioma de la Xbox 360 (0 = automático, según el idioma del teléfono).
    static final String[] IDIOMAS = {"Automático (idioma del teléfono)", "English", "日本語", "Deutsch",
            "Français", "Español", "Italiano", "한국어", "繁體中文", "Português", "简体中文", "Polski", "Русский"};

    private float d;
    private Typeface bold, medium;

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
        d = getResources().getDisplayMetrics().density;
        bold = getResources().getFont(R.font.montserrat_bold);
        medium = getResources().getFont(R.font.montserrat_medium);
        if (!new File(gameDir(), "default.xex").exists()) {
            LinearLayout col = pantalla();
            col.addView(texto("Copia los archivos del juego (default.xex y GameData) a:\n\n" + gameDir()
                    + "\n\nLuego vuelve a abrir la app.", medium, 16, 0xFFE8E8E8));
            setContentView(col);
            return;
        }
        if (ACCION_AJUSTES.equals(getIntent().getAction())) {
            mostrarAjustes();
        } else {
            iniciarJuego();
        }
    }

    private void iniciarJuego() {
        startActivity(new Intent(this, GameActivity.class));
        finish();
    }

    // ---- Piezas de la interfaz, con el estilo de la tarjeta y la pantalla de logros ----
    private LinearLayout pantalla() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding((int) (32 * d), (int) (24 * d), (int) (32 * d), (int) (24 * d));
        col.setBackgroundColor(0xFF14161A);
        return col;
    }

    private TextView texto(String t, Typeface tf, float sp, int color) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTypeface(tf);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private Button boton(String t, boolean principal, View.OnClickListener accion) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTypeface(bold);
        b.setTextSize(16);
        GradientDrawable fondo = new GradientDrawable();
        fondo.setCornerRadius(999 * d);
        if (principal) {
            fondo.setColor(0xFF6CC88C);
            b.setTextColor(0xFF14161A);
        } else {
            fondo.setColor(0xFF1E2127);
            fondo.setStroke((int) Math.max(1, 1.5f * d), 0xFF60666E);
            b.setTextColor(0xFFF6F6F6);
        }
        b.setBackground(fondo);
        b.setOnClickListener(accion);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (240 * d), (int) (52 * d));
        lp.topMargin = (int) (12 * d);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        b.setLayoutParams(lp);
        return b;
    }

    private TextView etiqueta(String t) {
        TextView v = texto(t, bold, 14, 0xFFB0B4BA);
        v.setGravity(Gravity.START);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (18 * d);
        v.setLayoutParams(lp);
        return v;
    }

    private GradientDrawable campo() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1E2127);
        g.setCornerRadius(14 * d);
        g.setStroke((int) Math.max(1, 1.5f * d), 0xFF60666E);
        return g;
    }

    // ---- Inicio ----
    private void mostrarInicio() {
        LinearLayout col = pantalla();
        col.addView(texto("BBT para Android", bold, 28, 0xFFF6F6F6));
        col.addView(texto("port hecho por Curved", medium, 14, 0xFF6CC88C));
        View espacio = new View(this);
        col.addView(espacio, new LinearLayout.LayoutParams(1, (int) (20 * d)));
        col.addView(boton("Jugar", true, v -> {
            startActivity(new Intent(this, GameActivity.class));
            finish();
        }));
        col.addView(boton("Ajustes", false, v -> mostrarAjustes()));
        setContentView(col);
    }

    // ---- Ajustes ----
    private void mostrarAjustes() {
        final SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        LinearLayout col = pantalla();
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(texto("Ajustes", bold, 24, 0xFFF6F6F6));

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        col.addView(form, new LinearLayout.LayoutParams((int) Math.min(420 * d,
                getResources().getDisplayMetrics().widthPixels * 0.85f), ViewGroup.LayoutParams.WRAP_CONTENT));

        form.addView(etiqueta("Nombre del jugador"));
        final EditText nombre = new EditText(this);
        nombre.setText(p.getString("nombre", ""));
        nombre.setHint("Curved");
        nombre.setSingleLine(true);
        nombre.setFilters(new InputFilter[] {new InputFilter.LengthFilter(15)});
        nombre.setTypeface(medium);
        nombre.setTextColor(0xFFF6F6F6);
        nombre.setHintTextColor(0xFF6E727A);
        nombre.setBackground(campo());
        nombre.setPadding((int) (14 * d), (int) (10 * d), (int) (14 * d), (int) (10 * d));
        form.addView(nombre);

        form.addView(etiqueta("Idioma del juego"));
        final Spinner idioma = new Spinner(this);
        ArrayAdapter<String> opciones = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, IDIOMAS) {
            @Override
            public View getView(int pos, View vista, ViewGroup padre) {
                TextView t = (TextView) super.getView(pos, vista, padre);
                t.setTextColor(0xFFF6F6F6);
                t.setTypeface(medium);
                return t;
            }
        };
        opciones.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        idioma.setAdapter(opciones);
        idioma.setSelection(Math.max(0, Math.min(IDIOMAS.length - 1, p.getInt("idioma", 0))));
        idioma.setBackground(campo());
        idioma.setPadding((int) (8 * d), (int) (6 * d), (int) (8 * d), (int) (6 * d));
        form.addView(idioma);

        final Switch saltar = new Switch(this);
        saltar.setText("Saltar el aviso de Xbox Live");
        saltar.setTypeface(medium);
        saltar.setTextColor(0xFFF6F6F6);
        saltar.setChecked(p.getBoolean("saltar_aviso", true));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = (int) (18 * d);
        form.addView(saltar, slp);

        col.addView(boton("Guardar", true, v -> {
            p.edit()
                    .putString("nombre", nombre.getText().toString().trim())
                    .putInt("idioma", idioma.getSelectedItemPosition())
                    .putBoolean("saltar_aviso", saltar.isChecked())
                    .apply();
            Toast.makeText(this, "Ajustes guardados", Toast.LENGTH_SHORT).show();
            iniciarJuego();
        }));
        col.addView(boton("Volver", false, v -> finish()));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF14161A);
        scroll.addView(col);
        setContentView(scroll);
    }
}
