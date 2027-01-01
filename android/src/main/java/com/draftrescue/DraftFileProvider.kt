package com.draftrescue

import androidx.core.content.FileProvider

/** Own subclass, so it cannot clash with a FileProvider declared by the app or another library. */
class DraftFileProvider : FileProvider()
