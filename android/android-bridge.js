// يخلي البرنامج جوه التطبيق يقدر يبعت الملفات ويطبع ويفتح الواتساب
(function () {
    if (!window.AndroidApp) return;
    function toB64(blob) {
        return new Promise(function (res, rej) {
            var r = new FileReader();
            r.onload = function () { res(String(r.result).split(',')[1] || ''); };
            r.onerror = rej;
            r.readAsDataURL(blob);
        });
    }
    function def(obj, key, fn) {
        try { Object.defineProperty(obj, key, { value: fn, configurable: true, writable: true }); } catch (e) { obj[key] = fn; }
    }
    def(navigator, 'canShare', function () { return true; });
    def(navigator, 'share', function (d) {
        d = d || {};
        if (d.files && d.files.length) {
            var f = d.files[0];
            return toB64(f).then(function (b) {
                AndroidApp.shareFile(b, f.name || 'file', f.type || 'application/octet-stream', d.text || '');
            });
        }
        var t = [d.text, d.url].filter(Boolean).join('\n');
        AndroidApp.shareText(t);
        return Promise.resolve();
    });
    window.print = function () { AndroidApp.print(document.title || 'تقرير'); };
    window.open = function (url) {
        if (url) { try { AndroidApp.openUrl(new URL(url, location.href).href); } catch (e) { AndroidApp.openUrl(String(url)); } }
        return null;
    };
    var origClick = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () {
        if (this.download && this.href && this.href.indexOf('blob:') === 0) {
            var name = this.download;
            fetch(this.href).then(function (r) { return r.blob(); }).then(function (b) {
                return toB64(b).then(function (x) { AndroidApp.shareFile(x, name, b.type || 'application/octet-stream', ''); });
            });
            return;
        }
        return origClick.call(this);
    };
})();
