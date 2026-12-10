package org.telegram.ui;

import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.messagefilter.FilterSettings;
import org.telegram.messenger.messagefilter.MessageFilterEngine;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextSettingsCell;

import static org.telegram.messenger.LocaleController.getString;

public final class MessageFilterSettingsActivity extends BaseFragment {
    private FilterSettings settings;

    @Override
    public View createView(Context context) {
        settings = FilterSettings.forUser(context, getUserConfig().getClientUserId());
        actionBar.setTitle(getString(R.string.ModMessageFilter));
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        TextCheckCell enabled = new TextCheckCell(context, getResourceProvider());
        enabled.setTextAndCheck(getString(R.string.ModFilterEnabled), settings.enabled(), true);
        enabled.setOnClickListener(v -> {
            settings.setEnabled(!settings.enabled(), getConnectionsManager().getCurrentTime());
            enabled.setChecked(settings.enabled());
        });
        rows.addView(enabled);
        TextCheckCell photos = new TextCheckCell(context, getResourceProvider());
        photos.setTextAndCheck(getString(R.string.ModFilterRecognizePhotos), settings.recognizesPhotos(), true);
        photos.setOnClickListener(v -> {
            settings.setRecognizesPhotos(!settings.recognizesPhotos());
            photos.setChecked(settings.recognizesPhotos());
        });
        rows.addView(photos);
        addRow(rows, R.string.ModFilterChats, this::chooseChat);
        addRow(rows, R.string.ModFilterRules, () -> editRules(false));
        addRow(rows, R.string.ModFilterExceptions, () -> editRules(true));
        addRow(rows, R.string.ModFilterPreview, this::preview);
        fragmentView = scroll;
        return fragmentView;
    }

    private void addRow(LinearLayout rows, int title, Runnable action) {
        TextSettingsCell row = new TextSettingsCell(rows.getContext(), getResourceProvider());
        row.setText(getString(title), true);
        row.setOnClickListener(v -> action.run());
        rows.addView(row);
    }

    private void chooseChat() {
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        DialogsActivity picker = new DialogsActivity(args);
        picker.setCurrentAccount(currentAccount);
        picker.setDelegate((fragment, chats, message, param, notify, date, repeat, topics) -> {
            if (chats.isEmpty()) {
                return false;
            }
            final long chatId = chats.get(0).dialogId;
            fragment.finishFragment();
            AndroidUtilities.runOnUIThread(() -> showChatSettings(chatId), 350);
            return true;
        });
        presentFragment(picker);
    }

    private void showChatSettings(long chatId) {
        if (getParentActivity() == null) {
            return;
        }
        final boolean selected = settings.chatSelected(chatId);
        final boolean history = settings.includesHistory(chatId);
        AlertDialog.Builder dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.ModFilterChats))
                .setItems(new CharSequence[] {
                        getString(selected ? R.string.ModFilterRemoveChat : R.string.ModFilterAddChat),
                        getString(history ? R.string.ModFilterNewOnly : R.string.ModFilterHistory)
                }, (window, which) -> {
                    int now = getConnectionsManager().getCurrentTime();
                    if (which == 0) {
                        settings.toggleChat(chatId, now);
                    } else {
                        if (!selected) {
                            settings.toggleChat(chatId, now);
                        }
                        settings.setIncludesHistory(chatId, !history);
                    }
                });
        showDialog(dialog.create());
    }

    private void editRules(boolean exceptions) {
        EditText input = input(exceptions ? settings.exceptions() : settings.rules(), R.string.ModFilterRuleHint);
        AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(exceptions ? R.string.ModFilterExceptions : R.string.ModFilterRules))
                .setView(input)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Save), null)
                .create();
        showDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String edited = input.getText().toString();
            try {
                settings.setRules(exceptions ? settings.rules() : edited,
                        exceptions ? edited : settings.exceptions());
                dialog.dismiss();
            } catch (IllegalArgumentException ex) {
                input.setError(getString(R.string.ModFilterInvalidRule));
            }
        });
    }

    private void preview() {
        EditText input = input("", R.string.ModFilterPreviewInput);
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.ModFilterPreview))
                .setView(input)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.ModFilterTest), (dialog, which) -> {
                    boolean matches = new MessageFilterEngine(settings.rules(), settings.exceptions())
                            .matches(input.getText());
                    AndroidUtilities.runOnUIThread(() -> showDialog(new AlertDialog.Builder(
                            getParentActivity(), getResourceProvider())
                            .setMessage(getString(matches ? R.string.ModFilterMatches : R.string.ModFilterDoesNotMatch))
                            .setPositiveButton(getString(R.string.OK), null)
                            .create()));
                })
                .create());
    }

    private EditText input(String value, int hint) {
        EditText input = new EditText(getParentActivity());
        input.setSingleLine(false);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        input.setHintTextColor(getThemedColor(Theme.key_dialogTextHint));
        input.setHint(getString(hint));
        input.setText(value);
        return input;
    }
}
