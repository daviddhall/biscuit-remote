package io.github.daviddhall.biscuit

import android.app.Activity

/** The released app only knows real pucks. The test build has its own version of this file. */
fun pickRadio(activity: Activity): Radio = PhoneRadio(activity.applicationContext)
