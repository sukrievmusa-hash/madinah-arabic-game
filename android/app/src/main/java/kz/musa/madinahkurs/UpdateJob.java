package kz.musa.madinahkurs;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** Раз в ~12 часов тихо проверяет обновление, даже когда приложение закрыто. */
public class UpdateJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            try {
                JSONObject j = Upd.fetch();
                if (j != null) {
                    int v = j.optInt("versionCode");
                    SharedPreferences sp = getSharedPreferences("upd", MODE_PRIVATE);
                    if (v > Upd.code(this) && sp.getInt("notified", 0) < v) { // про каждую версию — одно уведомление
                        Upd.notifyUpdate(this, j);
                        sp.edit().putInt("notified", v).apply();
                    }
                }
            } finally {
                jobFinished(p, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { return false; }
}
