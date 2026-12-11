package org.telegram.messenger.messagefilter;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Map;

public final class FilterSettings {
    private static final Map<Long, FilterSettings> instances = new HashMap<>();
    private final SharedPreferences preferences;
    private volatile MessageFilterEngine engine;
    private volatile int revision;

    public static synchronized FilterSettings forUser(Context context, long userId) {
        return instances.computeIfAbsent(userId, id -> new FilterSettings(context, id));
    }

    private FilterSettings(Context context, long userId) {
        preferences = context.getApplicationContext().getSharedPreferences(
                "message_filter_" + userId, Context.MODE_PRIVATE);
        engine = new MessageFilterEngine(rules(), exceptions());
    }

    public String rules() {
        return preferences.getString("rules", "");
    }

    public String exceptions() {
        return preferences.getString("exceptions", "");
    }

    public void setRules(String rules, String exceptions) {
        MessageFilterEngine compiled = new MessageFilterEngine(rules, exceptions);
        preferences.edit().putString("rules", rules).putString("exceptions", exceptions).apply();
        engine = compiled;
        revision++;
    }

    public boolean enabled() {
        return preferences.getBoolean("enabled", false);
    }

    public void setEnabled(boolean enabled, int serverTime) {
        if (enabled == enabled()) {
            return;
        }
        preferences.edit().putBoolean("enabled", enabled).putInt("enabled_at", serverTime).apply();
        revision++;
    }

    public boolean chatSelected(long chatId) {
        return preferences.contains(chatKey(chatId));
    }

    public void toggleChat(long chatId, int serverTime) {
        SharedPreferences.Editor changes = preferences.edit();
        if (chatSelected(chatId)) {
            changes.remove(chatKey(chatId)).remove(historyKey(chatId));
        } else {
            changes.putInt(chatKey(chatId), serverTime);
        }
        changes.apply();
        revision++;
    }

    public boolean includesHistory(long chatId) {
        return preferences.getBoolean(historyKey(chatId), false);
    }

    public void setIncludesHistory(long chatId, boolean include) {
        preferences.edit().putBoolean(historyKey(chatId), include).apply();
        revision++;
    }

    public boolean hides(long chatId, int messageId, int date, CharSequence text) {
        return isEligible(chatId, messageId, date) && engine.matches(text);
    }

    public String visibleText(long chatId, int messageId, int date, String text) {
        return isEligible(chatId, messageId, date) ? engine.visibleText(text) : text;
    }

    public boolean matchesException(CharSequence text) {
        return engine.matchesException(text);
    }

    public boolean isEligible(long chatId, int messageId, int date) {
        int selectedAt = preferences.getInt(chatKey(chatId), -1);
        return enabled() && selectedAt >= 0 && messageId > 0
                && (includesHistory(chatId) || date > Math.max(selectedAt, preferences.getInt("enabled_at", 0)))
                && !preferences.getBoolean(restoredKey(chatId, messageId), false);
    }

    public boolean recognizesPhotos() {
        return preferences.getBoolean("ocr", false);
    }

    public void setRecognizesPhotos(boolean value) {
        preferences.edit().putBoolean("ocr", value).apply();
        revision++;
    }

    public void restore(long chatId, int messageId) {
        preferences.edit().putBoolean(restoredKey(chatId, messageId), true).apply();
        revision++;
    }

    public int revision() {
        return revision;
    }

    private static String chatKey(long chatId) {
        return "chat_" + chatId;
    }

    private static String historyKey(long chatId) {
        return "history_" + chatId;
    }

    private static String restoredKey(long chatId, int messageId) {
        return "restored_" + chatId + "_" + messageId;
    }
}
