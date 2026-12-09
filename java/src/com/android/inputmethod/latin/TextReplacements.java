/*
 * Copyright (C) 2026 The UnknownOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.inputmethod.latin;

import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.os.Handler;
import android.os.Looper;
import android.provider.UserDictionary.Words;
import android.text.TextUtils;
import android.util.Log;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * UnknownOS: Text replacement. Keeps the shortcut -> phrase entries of the system user
 * dictionary (rows with a SHORTCUT, set up in Settings) in memory, so the keyboard can replace
 * a typed shortcut with its phrase when space or punctuation follows it.
 */
public final class TextReplacements {
    private static final String TAG = "TextReplacements";

    /** Same as the Settings limit: the longest shortcut that can be stored. */
    public static final int MAX_SHORTCUT_LENGTH = 48;

    private static final String[] PROJECTION = { Words.WORD, Words.SHORTCUT };
    private static final String SELECTION =
            Words.SHORTCUT + " IS NOT NULL AND " + Words.SHORTCUT + " != ''";

    private final Context mContext;
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final ContentObserver mObserver;
    /** Lower-cased shortcut -> phrase. Replaced as a whole, never changed in place. */
    private volatile Map<String, String> mReplacements = Collections.emptyMap();
    private volatile boolean mLoaded;

    public TextReplacements(final Context context) {
        mContext = context;
        mObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(final boolean selfChange) {
                reload();
            }
        };
        try {
            mContext.getContentResolver().registerContentObserver(
                    Words.CONTENT_URI, true, mObserver);
        } catch (final RuntimeException e) {
            Log.w(TAG, "Could not watch the user dictionary", e);
        }
        reload();
    }

    /** Loads again if the last load failed, for example before the first unlock. */
    public void reloadIfNeeded() {
        if (!mLoaded) reload();
    }

    public void reload() {
        mExecutor.execute(this::load);
    }

    private void load() {
        final HashMap<String, String> map = new HashMap<>();
        try (Cursor c = mContext.getContentResolver().query(
                Words.CONTENT_URI, PROJECTION, SELECTION, null, null)) {
            if (c == null) {
                return;
            }
            while (c.moveToNext()) {
                final String phrase = c.getString(0);
                final String shortcut = c.getString(1);
                if (TextUtils.isEmpty(phrase) || TextUtils.isEmpty(shortcut)
                        || shortcut.length() > MAX_SHORTCUT_LENGTH) {
                    continue;
                }
                map.put(shortcut.toLowerCase(Locale.ROOT), phrase);
            }
            mReplacements = map;
            mLoaded = true;
        } catch (final RuntimeException e) {
            // The provider may not be available yet (locked user, early boot).
            Log.w(TAG, "Could not load text replacements", e);
        }
    }

    public boolean isEmpty() {
        return mReplacements.isEmpty();
    }

    /** Returns the phrase for this shortcut (case is ignored), or null. */
    public String getPhrase(final String shortcut) {
        if (TextUtils.isEmpty(shortcut) || shortcut.length() > MAX_SHORTCUT_LENGTH) return null;
        return mReplacements.get(shortcut.toLowerCase(Locale.ROOT));
    }

    public void close() {
        try {
            mContext.getContentResolver().unregisterContentObserver(mObserver);
        } catch (final RuntimeException e) {
            // Nothing to do.
        }
        mExecutor.shutdownNow();
    }
}
