package com.dsh.albiontracker.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.fragment.app.Fragment;

import com.dsh.albiontracker.R;

/** Página negra que separa la sección principal de la de Datos. */
public final class DataSpacerPage extends Fragment {

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        FrameLayout black = new FrameLayout(getActivity());
        black.setBackgroundColor(getResources().getColor(R.color.bg, null));
        return black;
    }
}
