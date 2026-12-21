package io.github.luotianhao21.pangguai.community.app.captcha

/** What the captcha overlay produced for one login attempt. */
sealed interface CaptchaOutcome {
    /** The user solved the slider; [param] is the `captchaVerifyParam` (memory only). */
    data class Verified(val param: String) : CaptchaOutcome

    /** The user closed the overlay themselves (`onClose` reason `userDismiss`). */
    data object UserDismissed : CaptchaOutcome

    /** SDK error, empty parameter or init timeout — retryable. */
    data class Failed(val message: String) : CaptchaOutcome
}

/**
 * HTML and public constants of the Ali Cloud captcha, copied field-by-field from the official
 * PangGuai client (`AliyunCaptchaManager.captchaHtml()`, version 1.152.0).
 *
 * Kept free of Android types so the document can be asserted from plain JVM tests: the SDK only
 * works when the config script, element ids, option names and bridge calls match exactly.
 */
object AliyunCaptchaHtml {
    const val PREFIX = "90dsv7"
    const val SCENE_ID = "1vll7svy"
    const val REGION = "cn"
    const val SCRIPT_URL = "https://o.alicdn.com/captcha-frontend/aliyunCaptcha/AliyunCaptcha.js"
    const val BASE_URL = "https://o.alicdn.com"

    /** Name the JS side uses; the Kotlin bridge must be registered under this exact name. */
    const val BRIDGE_NAME = "QeCaptchaBridge"

    /** The official client waits 12 s for `captchaReady` before giving up. */
    const val INIT_TIMEOUT_MILLIS = 12_000L

    /** Only this close reason means "the user cancelled"; everything else is ignored. */
    const val USER_DISMISS_REASON = "userDismiss"

    fun isUserDismiss(reason: String?): Boolean = reason == USER_DISMISS_REASON

    val HTML: String = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no">
<script>
  window.AliyunCaptchaConfig = {
    region: "$REGION",
    prefix: "$PREFIX"
  };
</script>
<script type="text/javascript" src="$SCRIPT_URL"></script>
<style>
  html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: transparent; }
  #captcha-element { width: 0; height: 0; overflow: hidden; }
  #captcha-button { display: none; }
</style>
</head>
<body>
<div id="captcha-element"></div>
<button id="captcha-button" type="button"></button>
<script>
  var captcha;
  //@JavascriptInterface 注入的是 native 代理对象，不支持 obj[变量] 动态取方法，
  //必须逐个写成直接调用，否则静默失败、回调永远收不到
  function postVerify(p) { try { window.$BRIDGE_NAME.getCaptchaVerifyParam(p); } catch (e) {} }
  function postReady() { try { window.$BRIDGE_NAME.captchaReady(); } catch (e) {} }
  function postClose(p) { try { window.$BRIDGE_NAME.captchaClose(p); } catch (e) {} }
  function postError(p) { try { window.$BRIDGE_NAME.captchaError(p); } catch (e) {} }
  var pageWidth = window.innerWidth || 375;
  var rem = pageWidth <= 360 ? Math.floor(pageWidth / 360 * 100) / 100 : 1;
  window.initAliyunCaptcha({
    SceneId: "$SCENE_ID",
    mode: "popup",
    element: "#captcha-element",
    button: "#captcha-button",
    language: "cn",
    timeout: 10000,
    rem: rem,
    success: function(captchaVerifyParam) {
      postVerify(captchaVerifyParam);
    },
    fail: function(result) {
      console.log(result);
    },
    getInstance: function(instance) {
      captcha = instance;
      postReady();
      if (captcha && captcha.show) {
        captcha.show();
      }
    },
    onError: function(errorInfo) {
      var msg = (errorInfo && errorInfo.msg) ? errorInfo.msg : "error";
      postError(msg);
    },
    onClose: function(reason) {
      postClose(reason || "");
    }
  });
</script>
</body>
</html>
    """.trimIndent()
}
