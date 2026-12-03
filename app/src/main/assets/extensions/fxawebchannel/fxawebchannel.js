/* Forwards Firefox Accounts WebChannel events between accounts.firefox.com and Frost. */

const port = browser.runtime.connectNative("frostWebchannel");

// Frost -> FxA page
port.onMessage.addListener(event => {
  window.dispatchEvent(
    new CustomEvent("WebChannelMessageToContent", { detail: JSON.stringify(event) })
  );
});

// FxA page -> Frost
window.addEventListener("WebChannelMessageToChrome", e => {
  try {
    port.postMessage(JSON.parse(e.detail));
  } catch (err) {
    console.error("Frost WebChannel: bad message", err);
  }
});
