package com.qcom.aistack_objdetect;

import android.widget.RadioGroup;

/**
 * An iOS-style segmented control (e.g. Day | Night) built from a RadioGroup, used the same way the old Spinner was:
 * getSelectedItem() returns the label, setSelection(i) selects the i-th segment.
 */
public class ChoiceGroup {
    public interface Listener { void onChanged(int index); }

    private final RadioGroup group;
    private final int[] buttonIds;
    private final String[] labels;

    public ChoiceGroup(RadioGroup group, int[] buttonIds, String[] labels) {
        this.group = group;
        this.buttonIds = buttonIds;
        this.labels = labels;
    }

    public int getSelectedIndex() {
        int checked = group.getCheckedRadioButtonId();
        for (int i = 0; i < buttonIds.length; i++) {
            if (buttonIds[i] == checked) return i;
        }
        return 0;
    }

    public Object getSelectedItem() {
        return labels[getSelectedIndex()];
    }

    public void setSelection(int index) {
        group.check(buttonIds[index]);
    }

    public void setListener(Listener l) {
        group.setOnCheckedChangeListener((g, id) -> l.onChanged(getSelectedIndex()));
    }
}
