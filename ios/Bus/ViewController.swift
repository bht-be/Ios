import UIKit
import WebKit

/// Équivalent iOS de MainActivity.java :
///  - `src` (caché, dessous) charge le VRAI site tarikgo : son JavaScript tourne normalement.
///  - `web` (visible) affiche notre page (index.html) sous l'origine https://app.local/.
/// Toutes les 2 secondes, on lit les bus/horaires dans `src` (extract.js) et on les envoie à `web`.
final class ViewController: UIViewController, WKNavigationDelegate, WKScriptMessageHandler {

    private let site = URL(string: "https://tarikgo.somayar.com/")!
    private let host = URL(string: "https://app.local/")!

    private var web: WKWebView!
    private var src: WKWebView!

    private var mainReady = false
    private var needMap = true
    private var extractJs = ""
    private var timer: Timer?
    private var busy = false
    private var busySince = Date()
    private var lastFeed = Date()
    private var logBuf = ""

    // MARK: - Cycle de vie

    override func viewDidLoad() {
        super.viewDidLoad()
        let bg = UIColor(red: 0xF4 / 255.0, green: 0xF6 / 255.0, blue: 0xFB / 255.0, alpha: 1)
        view.backgroundColor = bg
        extractJs = resource("extract", "js")
        if extractJs.isEmpty { log("extract.js introuvable") }

        // --- WebView source (cachée sous la page) ---
        let sc = WKWebViewConfiguration()
        src = WKWebView(frame: view.bounds, configuration: sc)
        src.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        src.alpha = 0.01                       // doit rester dans la hiérarchie pour que iOS la fasse tourner
        src.isUserInteractionEnabled = false
        src.navigationDelegate = self
        view.addSubview(src)

        // --- WebView affichée ---
        let wc = WKWebViewConfiguration()
        wc.userContentController.add(self, name: "native")
        let stops = resource("stops", "json")
        let shim = resource("shim", "js").replacingOccurrences(of: "\"__STOPS__\"", with: jsString(stops))
        wc.userContentController.addUserScript(WKUserScript(source: shim, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        web = WKWebView(frame: view.bounds, configuration: wc)
        web.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        web.backgroundColor = bg
        web.scrollView.backgroundColor = bg
        web.navigationDelegate = self
        if #available(iOS 16.4, *) { web.isInspectable = true }
        view.addSubview(web)

        loadAll()

        timer = Timer(timeInterval: 2, target: self, selector: #selector(pump), userInfo: nil, repeats: true)
        RunLoop.main.add(timer!, forMode: .common)
        NotificationCenter.default.addObserver(self, selector: #selector(becameActive),
                                               name: UIApplication.didBecomeActiveNotification, object: nil)
    }

    deinit {
        timer?.invalidate()
        NotificationCenter.default.removeObserver(self)
    }

    /// Retour dans l'appli : lecture immédiate ; si la source est restée trop longtemps sans réponse, on la recharge.
    @objc private func becameActive() {
        if Date().timeIntervalSince(lastFeed) > 45 {
            src.load(URLRequest(url: site))
        }
        busy = false
        pump()
    }

    // MARK: - Chargement

    private func loadAll() {
        mainReady = false
        needMap = true
        src.load(URLRequest(url: site))
        // La page est lue dans l'appli ; leaflet.css / leaflet.js sont insérés dedans (pas de serveur local sur iOS).
        var html = resource("index", "html")
        html = html.replacingOccurrences(of: "<link rel=\"stylesheet\" href=\"/leaflet.css\">",
                                         with: "<style>" + resource("leaflet", "css") + "</style>")
        html = html.replacingOccurrences(of: "<script src=\"/leaflet.js\"></script>",
                                         with: "<script>" + resource("leaflet", "js") + "</script>")
        web.loadHTMLString(html, baseURL: host)
    }

    // MARK: - Lecture des bus (toutes les 2 s)

    @objc private func pump() {
        if busy && Date().timeIntervalSince(busySince) > 10 { busy = false }   // sécurité : une lecture bloquée ne gèle pas tout
        guard mainReady, !extractJs.isEmpty, !busy else { return }
        busy = true
        busySince = Date()
        let js = "window.__needMap=\(needMap ? 1 : 0);" + extractJs
        src.evaluateJavaScript(js) { [weak self] result, _ in
            guard let self = self else { return }
            self.busy = false
            guard let s = result as? String else {
                self.log("extraction: pas de résultat")
                return
            }
            self.lastFeed = Date()
            self.web.evaluateJavaScript("window.__feed&&window.__feed(JSON.parse(\(self.jsString(s))))", completionHandler: nil)
        }
    }

    // MARK: - Pont JavaScript → Swift (équivalent de AppNative)

    func userContentController(_ ucc: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let d = message.body as? [String: Any], let a = d["a"] as? String else { return }
        switch a {
        case "mapOk":
            needMap = false
        case "reload":
            loadAll()
        case "save":
            if let name = d["name"] as? String, let content = d["content"] as? String { save(name, content) }
        default:
            break
        }
    }

    /// Écrit dans Fichiers › Sur mon iPhone › Bus (visible grâce à UIFileSharingEnabled).
    private func save(_ name: String, _ content: String) {
        let safe = name.replacingOccurrences(of: "/", with: "_")
        guard let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first else { return }
        do {
            try content.write(to: dir.appendingPathComponent(safe), atomically: true, encoding: .utf8)
        } catch {
            log("enregistrement: \(error.localizedDescription)")
        }
    }

    // MARK: - Navigation

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        if webView === web {
            mainReady = false
            needMap = true
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        if webView === web {
            mainReady = true
        } else {
            log("source chargée: \(webView.url?.absoluteString ?? "")")
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        if webView === src { log("source erreur: \(error.localizedDescription)") }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        if webView === src { log("source erreur: \(error.localizedDescription)") }
    }

    // MARK: - Outils

    private func resource(_ name: String, _ ext: String) -> String {
        guard let u = Bundle.main.url(forResource: name, withExtension: ext),
              let s = try? String(contentsOf: u, encoding: .utf8) else { return "" }
        return s
    }

    /// Texte -> littéral JavaScript entre guillemets (échappements corrects).
    private func jsString(_ s: String) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: [s], options: []),
              let arr = String(data: data, encoding: .utf8), arr.count >= 2 else { return "\"\"" }
        return String(arr.dropFirst().dropLast())
    }

    private func log(_ s: String) {
        let f = DateFormatter()
        f.dateFormat = "HH:mm:ss"
        logBuf += f.string(from: Date()) + "  " + s + "\n"
        if logBuf.count > 6000 { logBuf = String(logBuf.suffix(4000)) }
        web?.evaluateJavaScript("window.__nlog=\(jsString(logBuf))", completionHandler: nil)
    }
}
