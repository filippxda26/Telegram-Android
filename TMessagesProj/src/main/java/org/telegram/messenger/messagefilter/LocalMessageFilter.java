package org.telegram.messenger.messagefilter;

import android.content.Context;
import android.util.LruCache;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** UI-thread shared filter. OCR results are bounded, account-scoped and memory-only. */
public final class LocalMessageFilter {
    private static final LruCache<String, String> recognized = new LruCache<String, String>(256 * 1024) {
        @Override protected int sizeOf(String key, String value) {
            return Math.max(1, key.length() + value.length());
        }
    };
    private static final Set<String> pending = new HashSet<>();

    private LocalMessageFilter() {}

    public static FilterSettings settings(Context context, int account) {
        return FilterSettings.forUser(context, UserConfig.getInstance(account).getClientUserId());
    }

    private static boolean eligible(Context context, MessageObject message) {
        if (context == null || message == null || message.messageOwner == null
                || message.contentType != 0 || DialogObject.isEncryptedDialog(message.getDialogId())
                || message.isSponsored() || message.needDrawBluredPreview() || message.isSensitive()
                || message.storyItem != null) {
            return false;
        }
        return settings(context, message.currentAccount)
                .isEligible(message.getDialogId(), message.getId(), message.messageOwner.date);
    }

    private static String caption(MessageObject message) {
        return message.messageOwner.message == null ? "" : message.messageOwner.message;
    }

    private static String recognizedText(Context context, MessageObject message, FilterSettings filter) {
        if (!filter.recognizesPhotos() || !message.isPhoto()) {
            return null;
        }
        TLRPC.Photo photo = message.getPhoto();
        if (photo == null) return null;
        File image = FileLoader.getInstance(message.currentAccount).getPathToMessage(message.messageOwner, false);
        if (image == null || !image.isFile() || image.length() == 0 || image.length() > 20L * 1024 * 1024) {
            return null;
        }
        final int account = message.currentAccount;
        final long user = UserConfig.getInstance(account).getClientUserId();
        final long dialog = message.getDialogId();
        final String key = account + ":" + user + ":" + dialog + ":" + message.getId()
                + ":" + message.messageOwner.edit_date + ":" + photo.id + ":" + image.length()
                + ":" + image.lastModified();
        String cached = recognized.get(key);
        if (cached != null) return cached;
        if (!pending.add(key)) return null;
        Context application = context.getApplicationContext();
        if (!LocalOCR.schedule(() -> {
            String result = null;
            try {
                result = LocalOCR.recognize(application, image);
            } catch (RuntimeException | LinkageError ignored) {
                // Invalid image or unavailable native OCR: do not suppress unknown content.
            }
            final String text = result == null ? "" : result.substring(0, Math.min(16384, result.length()));
            AndroidUtilities.runOnUIThread(() -> {
                pending.remove(key);
                if (UserConfig.getInstance(account).getClientUserId() != user) return;
                recognized.put(key, text);
                NotificationCenter.getInstance(account).postNotificationName(
                        NotificationCenter.localMessageFilterUpdated, dialog);
            });
        })) {
            pending.remove(key);
        }
        return null;
    }

    public static boolean hides(Context context, MessageObject message) {
        if (!eligible(context, message)) return false;
        FilterSettings filter = settings(context, message.currentAccount);
        String caption = caption(message);
        if (filter.matchesException(caption)) return false;
        String ocr = recognizedText(context, message, filter);
        String text = ocr == null || ocr.isEmpty() ? caption : caption.isEmpty() ? ocr : caption + "\n" + ocr;
        return filter.hides(message.getDialogId(), message.getId(), message.messageOwner.date, text);
    }

    public static boolean activeFor(Context context, MessageObject message) {
        if (context == null || message == null) return false;
        FilterSettings filter = settings(context, message.currentAccount);
        return filter.enabled() && filter.chatSelected(message.getDialogId());
    }

    /** Snapshot of the locally visible gallery; do not reload unfiltered pages into it. */
    public static java.util.ArrayList<MessageObject> visibleGallery(Context context, List<MessageObject> source) {
        java.util.ArrayList<MessageObject> result = new java.util.ArrayList<>();
        for (MessageObject message : source) {
            if (!hides(context, message)) result.add(message);
        }
        return result;
    }

    public static boolean hasActiveChat(Context context, List<MessageObject> source) {
        for (MessageObject message : source) {
            if (activeFor(context, message)) return true;
        }
        return false;
    }

    public static android.view.View hiddenRow(Context context) {
        android.view.View view = new android.view.View(context);
        view.setLayoutParams(new androidx.recyclerview.widget.RecyclerView.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0));
        view.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    /** Hide the complete album to preserve the original grid; exceptions win for the album. */
    public static boolean hidesAlbum(Context context, List<MessageObject> messages) {
        if (messages == null || messages.isEmpty()) return false;
        boolean matched = false;
        boolean allowed = true;
        for (MessageObject message : messages) {
            if (!eligible(context, message)) {
                allowed = false;
                continue;
            }
            FilterSettings filter = settings(context, message.currentAccount);
            String caption = caption(message);
            String ocr = recognizedText(context, message, filter);
            String text = ocr == null || ocr.isEmpty() ? caption : caption.isEmpty() ? ocr : caption + "\n" + ocr;
            if (filter.matchesException(text)) allowed = false;
            if (filter.hides(message.getDialogId(), message.getId(), message.messageOwner.date, text)) matched = true;
        }
        return allowed && matched;
    }
}
