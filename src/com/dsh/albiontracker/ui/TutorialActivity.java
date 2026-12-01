package com.dsh.albiontracker.ui;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dsh.albiontracker.R;

/** Guía rápida de uso del cliente de datos. */
public final class TutorialActivity extends BaseActivity {

    /**
     * Pasos del tutorial: título, cuerpo y consejo. Todo el texto vive en
     * {@code res/values/strings_tutorial.xml} (y su versión inglesa), así que
     * el número del paso es el único texto que se genera aquí.
     */
    private static final int[][] STEPS = {
            {R.string.tutorial_step1_title, R.string.tutorial_step1_body,
                    R.string.tutorial_step1_hint},
            {R.string.tutorial_step2_title, R.string.tutorial_step2_body,
                    R.string.tutorial_step2_hint},
            {R.string.tutorial_step3_title, R.string.tutorial_step3_body,
                    R.string.tutorial_step3_hint},
            {R.string.tutorial_step4_title, R.string.tutorial_step4_body,
                    R.string.tutorial_step4_hint}
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_client_shell);
        TextView titleView = (TextView) findViewById(R.id.client_title);
        if (titleView != null) {
            titleView.setText(getString(R.string.tutorial_title));
        }
        View back = findViewById(R.id.client_back);
        if (back != null) {
            back.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    finish();
                }
            });
        }
        View contentView = findViewById(R.id.client_content);
        if (!(contentView instanceof LinearLayout)) {
            return;
        }
        LinearLayout content = (LinearLayout) contentView;
        ClientUi.section(this, content, getString(R.string.tutorial_section));
        for (int i = 0; i < STEPS.length; i++) {
            LinearLayout card = ClientUi.card(this, content);
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.TOP);
            TextView number = new TextView(this);
            number.setText(String.valueOf(i + 1));
            number.setTextSize(14f);
            number.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            number.setTextColor(getResources().getColor(R.color.m3_on_primary, null));
            number.setGravity(Gravity.CENTER);
            number.setBackgroundResource(R.drawable.bg_btn_primary);
            int size = ClientUi.dp(this, 26);
            head.addView(number, new LinearLayout.LayoutParams(size, size));
            TextView title = new TextView(this);
            title.setText(getString(STEPS[i][0]));
            title.setTextSize(16f);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            title.setTextColor(getResources().getColor(R.color.m3_on_surface, null));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = ClientUi.dp(this, 10);
            head.addView(title, tlp);
            card.addView(head);
            ClientUi.body(this, card, getString(STEPS[i][1]));
            ClientUi.body(this, card, getString(STEPS[i][2]));
        }
    }
}
