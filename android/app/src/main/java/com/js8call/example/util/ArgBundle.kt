package com.js8call.example.util

import android.os.Bundle

/** Navigation arguments holding the one string [value] under [key]. */
fun argBundle(key: String, value: String?): Bundle = Bundle().apply { putString(key, value) }
