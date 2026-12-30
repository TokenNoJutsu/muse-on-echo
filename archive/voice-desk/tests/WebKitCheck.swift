// Standalone, nonpersistent WebKit smoke test. No access to Safari's profile or devices.
import AppKit
import WebKit

@MainActor
final class Check: NSObject, WKNavigationDelegate {
    private let screen: WKWebView
    private let origin: URL

    init(_ url: URL) {
        origin = url
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        screen = WKWebView(frame: NSRect(x: 0, y: 0, width: 960, height: 480), configuration: config)
        super.init()
        screen.navigationDelegate = self
    }

    func run() {
        screen.load(URLRequest(url: origin))
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        Task { @MainActor in
            let script = """
            const button = document.getElementById("source");
            for (let n = 0; n < 50 && button.disabled; n++) {
                await new Promise(done => setTimeout(done,100));
            }
            if (button.disabled || document.querySelector("#mode").textContent !== "Mac handoff")
                throw Error("Terminal did not start in Muse handoff mode");
            const orb = document.querySelector(".orb").getBoundingClientRect();
            if (orb.width < 64 || Math.abs(orb.width-orb.height) > 1) throw Error("Bad talk button dimensions");
            const question = document.getElementById("prompt");
            question.value = "Review on my Mac";
            question.dispatchEvent(new Event("input"));
            document.querySelector("#submit").click();
            if (document.querySelector(".review")?.textContent !== question.value)
                throw Error("Missing review");
            document.querySelector("#dismiss").click();
            if (!document.querySelector("#shade").hidden) throw Error("Could not cancel");
            return "WebKit passed at " + innerWidth + " x " + innerHeight + " with Mac handoff, layout and draft cancellation.";
            """
            do {
                let answer = try await webView.callAsyncJavaScript(script, arguments: [:], in: nil, contentWorld: .page)
                print(answer as? String ?? "WebKit passed")
                exit(0)
            } catch {
                print("WebKit test failed:",error)
                exit(1)
            }
        }
    }
}

guard CommandLine.arguments.count == 2, let url = URL(string: CommandLine.arguments[1]),
      url.host == "127.0.0.1", url.scheme == "http", url.port != nil else {
    print("Supply a running local Voice Desk URL.")
    exit(2)
}
let app = NSApplication.shared
app.setActivationPolicy(.prohibited)
let test = MainActor.assumeIsolated { Check(url) }
DispatchQueue.main.async { test.run() }
DispatchQueue.main.asyncAfter(deadline:.now()+18) { print("WebKit timed out"); exit(1) }
app.run()
