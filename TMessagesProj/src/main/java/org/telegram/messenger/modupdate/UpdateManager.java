package org.telegram.messenger.modupdate;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.telegram.messenger.LocaleController.getString;

public final class UpdateManager {
    public static final long CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
    private static final long REMINDER_INTERVAL_MS = 24 * 60 * 60 * 1000L;
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static boolean checking;
    private static UpdateVerifier.Update available;
    private static AlertDialog activeDialog;

    private UpdateManager() {
    }

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("project_updates", Context.MODE_PRIVATE);
    }

    public static void check(Activity activity, boolean manual, Runnable done) {
        if (checking) {
            done.run();
            return;
        }
        SharedPreferences preferences = settings(activity);
        if (!manual && (!preferences.getBoolean("automatic", true) || BuildConfig.MOD_UPDATE_PUBLIC_KEY.isEmpty())) {
            done.run();
            return;
        }
        long elapsed = System.currentTimeMillis() - preferences.getLong("last_check", 0);
        if (!manual && elapsed >= 0 && elapsed < CHECK_INTERVAL_MS) {
            if (available != null) {
                offer(activity, available, false);
            }
            done.run();
            return;
        }
        checking = true;
        worker.execute(() -> {
            UpdateVerifier.Update update = null;
            int error = 0;
            try {
                update = UpdateChecker.check(activity.getApplicationContext());
                preferences.edit().putLong("last_check", System.currentTimeMillis()).apply();
            } catch (IllegalStateException ex) {
                error = R.string.ModUpdateNotConfigured;
            } catch (SecurityException ex) {
                error = R.string.ModUpdateVerifyFailed;
            } catch (Exception ex) {
                error = R.string.ModUpdateUnavailable;
            }
            UpdateVerifier.Update result = update;
            int failure = error;
            ui.post(() -> {
                checking = false;
                done.run();
                if (!valid(activity)) {
                    return;
                }
                if (failure == 0) {
                    available = result;
                }
                if (result != null) {
                    offer(activity, result, manual);
                } else if (manual) {
                    showMessage(activity, failure == 0 ? R.string.YourVersionIsLatest : failure);
                }
            });
        });
    }

    public static void openSettings(Activity activity) {
        SharedPreferences preferences = settings(activity);
        boolean automatic = preferences.getBoolean("automatic", true);
        boolean automaticDownload = preferences.getBoolean("auto_download", false);
        boolean wifi = preferences.getBoolean("wifi", true);
        long checkedAt = preferences.getLong("last_check", 0);
        String checkTime = checkedAt == 0 ? "—" : DateFormat.getDateTimeInstance().format(new Date(checkedAt));
        String version = available == null ? "—" : available.version();
        new AlertDialog.Builder(activity)
                .setTitle(getString(R.string.ModUpdates))
                .setMessage(BuildConfig.BUILD_VERSION_STRING + " → " + version + "\n" + checkTime)
                .setItems(new CharSequence[] {
                        getString(R.string.ModUpdateCheck),
                        toggleLabel(R.string.ModUpdateAutoCheck, automatic),
                        toggleLabel(R.string.ModUpdateAutoDownload, automaticDownload),
                        toggleLabel(R.string.ModUpdateWifiOnly, wifi),
                        getString(R.string.ModUpdateClear)
                }, (dialog, index) -> {
                    switch (index) {
                        case 0:
                            check(activity, true, () -> {});
                            break;
                        case 1:
                            preferences.edit().putBoolean("automatic", !automatic).apply();
                            break;
                        case 2:
                            preferences.edit().putBoolean("auto_download", !automaticDownload).apply();
                            break;
                        case 3:
                            preferences.edit().putBoolean("wifi", !wifi).apply();
                            break;
                        case 4:
                            new UpdateDownloader(activity, preferences).clear();
                            break;
                    }
                }).show();
    }

    private static CharSequence toggleLabel(int name, boolean enabled) {
        return (enabled ? "✓  " : "○  ") + getString(name);
    }

    private static void offer(Activity activity, UpdateVerifier.Update update, boolean manual) {
        if (!valid(activity) || (activeDialog != null && activeDialog.isShowing())) {
            return;
        }
        SharedPreferences preferences = settings(activity);
        if (!manual && update.version().equals(preferences.getString("later_version", ""))
                && System.currentTimeMillis() < preferences.getLong("later_until", 0)) {
            return;
        }
        UpdateDownloader downloader = new UpdateDownloader(activity, preferences);
        UpdateDialog dialog = new UpdateDialog(activity, preferences, downloader, update);
        AlertDialog shown = dialog.show(!manual && preferences.getBoolean("auto_download", false));
        activeDialog = shown;
        shown.setOnDismissListener(ignored -> {
            if (activeDialog == shown) {
                activeDialog = null;
            }
        });
    }

    private static boolean valid(Activity activity) {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    private static void showMessage(Activity activity, int message) {
        new AlertDialog.Builder(activity)
                .setTitle(getString(R.string.ModUpdates))
                .setMessage(getString(message))
                .setPositiveButton(getString(R.string.OK), null)
                .show();
    }

    private static final class UpdateDialog {
        private final Activity activity;
        private final SharedPreferences preferences;
        private final UpdateDownloader downloader;
        private final UpdateVerifier.Update update;
        private final AlertDialog dialog;
        private final ProgressBar bar;
        private final TextView status;
        private long downloadId = -1;
        private long lastBytes;
        private long lastMeasure;

        UpdateDialog(Activity activity, SharedPreferences preferences, UpdateDownloader downloader,
                     UpdateVerifier.Update update) {
            this.activity = activity;
            this.preferences = preferences;
            this.downloader = downloader;
            this.update = update;

            LinearLayout contents = new LinearLayout(activity);
            contents.setOrientation(LinearLayout.VERTICAL);
            contents.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(12),
                    AndroidUtilities.dp(24), AndroidUtilities.dp(12));
            ImageView icon = new ImageView(activity);
            icon.setImageResource(R.drawable.menu_download_round);
            icon.setColorFilter(Theme.getColor(Theme.key_dialogTextBlue));
            LinearLayout.LayoutParams iconLayout = new LinearLayout.LayoutParams(
                    AndroidUtilities.dp(30), AndroidUtilities.dp(30));
            iconLayout.gravity = Gravity.CENTER_HORIZONTAL;
            contents.addView(icon, iconLayout);
            status = new TextView(activity);
            status.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
            contents.addView(status);
            bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setVisibility(View.GONE);
            contents.addView(bar);

            String installed = BuildConfig.BUILD_VERSION_STRING;
            CharSequence name = activity.getApplicationInfo().loadLabel(activity.getPackageManager());
            dialog = new AlertDialog.Builder(activity)
                    .setTitle(getString(R.string.ModUpdateAvailable))
                    .setMessage(name + "\n" + installed + " → " + update.version() + "\n"
                            + AndroidUtilities.formatFileSize(update.size()) + "\n\n" + update.changelog())
                    .setView(contents)
                    .setPositiveButton(getString(R.string.ModUpdateDownload), null)
                    .setNegativeButton(getString(R.string.ModUpdateLater), null)
                    .setNeutralButton(getString(R.string.ModUpdateMinimize), null)
                    .create();
        }

        AlertDialog show(boolean autoDownload) {
            dialog.show();
            button(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> dialog.dismiss());
            button(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> later());
            resetButton();
            long existing = downloader.existing(update);
            if (existing >= 0) {
                watch(existing);
            } else if (autoDownload) {
                start();
            }
            return dialog;
        }

        private TextView button(int id) {
            return (TextView) dialog.getButton(id);
        }

        private void resetButton() {
            button(AlertDialog.BUTTON_POSITIVE).setText(getString(R.string.ModUpdateDownload));
            button(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
            button(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> start());
            button(AlertDialog.BUTTON_NEUTRAL).setVisibility(View.GONE);
        }

        private void start() {
            try {
                watch(downloader.start(update, preferences.getBoolean("wifi", true), getString(R.string.ModUpdateAvailable)));
            } catch (UpdateDownloader.NoSpace ex) {
                failed(R.string.ModUpdateNoSpace);
            } catch (Exception ex) {
                failed(R.string.ModUpdateDownloadFailed);
            }
        }

        private void watch(long id) {
            downloadId = id;
            lastBytes = 0;
            lastMeasure = SystemClock.elapsedRealtime();
            button(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            button(AlertDialog.BUTTON_NEUTRAL).setVisibility(View.VISIBLE);
            button(AlertDialog.BUTTON_NEGATIVE).setText(getString(R.string.Cancel));
            button(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
                downloader.clear();
                dialog.dismiss();
            });
            bar.setVisibility(View.VISIBLE);
            poll();
        }

        private void poll() {
            if (!dialog.isShowing() || !valid(activity)) {
                return;
            }
            UpdateDownloader.Progress progress = downloader.progress(downloadId);
            if (progress.status() == DownloadManager.STATUS_SUCCESSFUL) {
                verify(false);
                return;
            }
            if (progress.status() == DownloadManager.STATUS_FAILED) {
                failed(progress.reason() == DownloadManager.ERROR_INSUFFICIENT_SPACE
                        ? R.string.ModUpdateNoSpace : R.string.ModUpdateDownloadFailed);
                return;
            }
            long now = SystemClock.elapsedRealtime();
            long loaded = Math.max(0, progress.loaded());
            int percent = (int) Math.min(100, loaded * 100.0 / update.size());
            long speed = Math.max(0, loaded - lastBytes) * 1000 / Math.max(1, now - lastMeasure);
            lastBytes = loaded;
            lastMeasure = now;
            bar.setProgress(percent);
            status.setText(percent + "% · " + AndroidUtilities.formatFileSize(loaded)
                    + " / " + AndroidUtilities.formatFileSize(update.size())
                    + (speed == 0 ? "" : " · " + AndroidUtilities.formatFileSize(speed) + "/s · "
                    + AndroidUtilities.formatDuration((int) Math.max(0, (update.size() - loaded) / speed), false)));
            ui.postDelayed(this::poll, 1000);
        }

        private void verify(boolean install) {
            button(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            status.setText(getString(R.string.ModUpdateVerifying));
            worker.execute(() -> {
                File verified = null;
                try {
                    File file = downloader.file(update);
                    if (UpdateVerifier.canInstall(activity.getApplicationContext(), file, update)) {
                        verified = file;
                    }
                } catch (Exception ignored) {
                    // Invalid or unavailable packages never reach the installer.
                }
                File file = verified;
                ui.post(() -> {
                    if (!dialog.isShowing() || !valid(activity)) {
                        return;
                    }
                    if (file == null) {
                        failed(R.string.ModUpdateVerifyFailed);
                    } else {
                        status.setText(getString(R.string.ModUpdateReady));
                        bar.setVisibility(View.GONE);
                        button(AlertDialog.BUTTON_NEGATIVE).setText(getString(R.string.ModUpdateLater));
                        button(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> later());
                        button(AlertDialog.BUTTON_POSITIVE).setText(getString(R.string.ModUpdateInstall));
                        button(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        button(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> verify(true));
                        if (install) {
                            try {
                                ApkInstaller.open(activity, file);
                            } catch (RuntimeException ex) {
                                status.setText(getString(R.string.ModUpdateInstallFailed));
                            }
                        }
                    }
                });
            });
        }

        private void failed(int message) {
            downloader.clear();
            resetButton();
            button(AlertDialog.BUTTON_NEGATIVE).setText(getString(R.string.ModUpdateLater));
            button(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> later());
            status.setText(getString(message));
            bar.setVisibility(View.GONE);
        }

        private void later() {
            preferences.edit().putString("later_version", update.version())
                    .putLong("later_until", System.currentTimeMillis() + REMINDER_INTERVAL_MS).apply();
            dialog.dismiss();
        }
    }
}
