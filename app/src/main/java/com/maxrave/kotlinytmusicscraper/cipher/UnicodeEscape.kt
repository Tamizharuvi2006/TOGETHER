// Adapted from maxrave-dev/core Android implementation, GPL-3.0.
package com.maxrave.kotlinytmusicscraper.cipher

internal fun unicodeEscape(code: Int): String = "\\u%04x".format(code)
