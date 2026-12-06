package com.example.campusevents.summary;

import androidx.core.content.FileProvider;

/** Own subclass so the merged manifest never collides with another module's FileProvider entry. */
public final class NotePhotoProvider extends FileProvider {
}
