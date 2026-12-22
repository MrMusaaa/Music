package com.example

object GoogleSignInHelper {
    const val IN_APP_SIGN_IN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=false&hl=tr&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26hl%3Dtr%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"

    /**
     * Always opens Google Sign-In directly inside the app's WebView so authentication
     * and session cookies stay 100% inside YT Music without opening Chrome.
     */
    fun openInAppGoogleSignIn(webView: BackgroundWebView?) {
        AdBlocker.isAuthFlowActive = true
        webView?.loadUrl(IN_APP_SIGN_IN_URL)
    }
}
