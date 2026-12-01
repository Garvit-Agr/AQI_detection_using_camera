package com.qcom.aistack_objdetect;

import android.content.Intent;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;

/** Older shortcuts open the measurements within Benchmark. */
public class DeviceLabActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        startActivity(new Intent(this, BenchmarkActivity.class).putExtra("task", 3));
        finish();
    }
}
