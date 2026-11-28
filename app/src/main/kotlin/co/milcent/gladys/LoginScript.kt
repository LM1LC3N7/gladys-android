package co.milcent.gladys

/**
 * The script that puts the credentials of the native login form into the login page of
 * the Gladys at home, and sends it.
 *
 * Why: Chromium never hands an HTTP page (http://gladys.lan) to the autofill service of
 * Android, so password managers cannot fill it in the WebView; they fill native fields.
 */
object LoginScript {
    /** Answer of the script when the page has no login fields. */
    const val NO_FIELDS = "no-fields"

    /**
     * Sets both fields through the native value setter and fires `input` (what the Preact
     * handlers of the Gladys front listen to), then submits the form a moment later, once
     * the store of the front holds the values.
     */
    fun fill(email: String, password: String): String =
        """
        (function (email, password) {
          var user = document.querySelector('input[autocomplete="username"], input[type="email"]');
          var secret = document.querySelector('input[type="password"]');
          if (!user || !secret) return '$NO_FIELDS';
          var setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
          [[user, email], [secret, password]].forEach(function (pair) {
            setter.call(pair[0], pair[1]);
            pair[0].dispatchEvent(new Event('input', { bubbles: true }));
            pair[0].dispatchEvent(new Event('change', { bubbles: true }));
          });
          setTimeout(function () {
            var form = secret.form;
            if (form && form.requestSubmit) form.requestSubmit();
            else if (form) form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
          }, 100);
          return 'ok';
        })(${jsString(email)}, ${jsString(password)});
        """.trimIndent()

    /** [value] as a JavaScript string literal: nothing in it can end the literal or the script. */
    fun jsString(value: String): String =
        buildString {
            append('"')
            for (c in value) {
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c.code < 0x20 || c == '\u2028' || c == '\u2029' || c == '<' || c == '>' ->
                        append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }
}
