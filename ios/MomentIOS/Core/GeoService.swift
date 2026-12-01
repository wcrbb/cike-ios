import Foundation
import CoreLocation
import UIKit

/// 单次定位 + WGS84->GCJ02 坐标转换 + 高德 Web API 逆地理编码（与安卓 Loc.java / Geo.java 完全一致）
final class GeoService: NSObject, CLLocationManagerDelegate {
    static let shared = GeoService()

    private let manager = CLLocationManager()
    private var pendingCallback: ((CLLocation?) -> Void)?
    private var timeoutWork: DispatchWorkItem?

    private override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
    }

    func requestSingleLocation(completion: @escaping (CLLocation?) -> Void) {
        pendingCallback = completion
        let status = manager.authorizationStatus
        if status == .denied || status == .restricted {
            pendingCallback = nil
            completion(nil)
            return
        }
        timeoutWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, let cb = self.pendingCallback else { return }
            self.pendingCallback = nil
            self.manager.stopUpdatingLocation()
            cb(self.manager.location)
        }
        timeoutWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 12, execute: work)

        if status == .notDetermined {
            manager.requestWhenInUseAuthorization()
        } else {
            manager.startUpdatingLocation()
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        guard pendingCallback != nil else { return }
        let st = manager.authorizationStatus
        if st == .authorizedWhenInUse || st == .authorizedAlways {
            manager.startUpdatingLocation()
        } else if st == .denied || st == .restricted {
            finish(with: nil)
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last else { return }
        finish(with: loc)
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        finish(with: manager.location)
    }

    private func finish(with loc: CLLocation?) {
        timeoutWork?.cancel()
        timeoutWork = nil
        manager.stopUpdatingLocation()
        if let cb = pendingCallback {
            pendingCallback = nil
            DispatchQueue.main.async { cb(loc) }
        }
    }

    // MARK: - 高德逆地理编码（只显示地名文字，绝不显示经纬度与误差）
    static func resolvePlace(lat: Double, lon: Double, apiKey: String, completion: @escaping (String?) -> Void) {
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else {
            completion(nil)
            return
        }
        let (glat, glon) = wgs84ToGcj02(lat: lat, lon: lon)
        let locParam = String(format: "%.6f,%.6f", glon, glat)
        guard let encodedKey = key.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://restapi.amap.com/v3/geocode/regeo?key=\(encodedKey)&location=\(locParam)&extensions=all&radius=500") else {
            completion(nil)
            return
        }
        var req = URLRequest(url: url, timeoutInterval: 8)
        req.httpMethod = "GET"
        URLSession.shared.dataTask(with: req) { data, _, _ in
            guard let data = data,
                  let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  (json["status"] as? String) == "1",
                  let regeo = json["regeocode"] as? [String: Any] else {
                DispatchQueue.main.async { completion(nil) }
                return
            }
            let place = extractFriendlyName(regeo)
            DispatchQueue.main.async { completion(place.isEmpty ? nil : place) }
        }.resume()
    }

    static func retryPendingGeocodes(onUpdated: @escaping () -> Void) {
        let key = MomentPrefs.shared.amapKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { return }
        let items = MomentDB.shared.needGeocode()
        guard !items.isEmpty else { return }
        for item in items {
            guard let la = item.lat, let lo = item.lon else { continue }
            resolvePlace(lat: la, lon: lo, apiKey: key) { place in
                if let p = place, !p.isEmpty {
                    MomentDB.shared.setAddress(item.id, address: p)
                    onUpdated()
                }
            }
        }
    }

    private static func extractFriendlyName(_ regeo: [String: Any]) -> String {
        let comp = regeo["addressComponent"] as? [String: Any] ?? [:]
        let township = str(comp["township"])
        let district = str(comp["district"])
        let city = str(comp["city"]).isEmpty ? str(comp["province"]) : str(comp["city"])

        var poiName = ""
        if let pois = regeo["pois"] as? [[String: Any]], let first = pois.first {
            poiName = str(first["name"])
        }
        if poiName.isEmpty, let aois = regeo["aois"] as? [[String: Any]], let first = aois.first {
            poiName = str(first["name"])
        }
        let prefix = !township.isEmpty ? township : (!district.isEmpty ? district : city)
        if !prefix.isEmpty && !poiName.isEmpty {
            return prefix == poiName ? poiName : "\(prefix) · \(poiName)"
        }
        let formatted = str(regeo["formatted_address"])
        return !formatted.isEmpty ? formatted : prefix
    }

    private static func str(_ v: Any?) -> String {
        (v as? String) ?? ""
    }

    static func openInSystemMaps(lat: Double, lon: Double, name: String) {
        let label = (name.isEmpty ? "记录位置" : name).addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        if let url = URL(string: "http://maps.apple.com/?ll=\(lat),\(lon)&q=\(label)") {
            UIApplication.shared.open(url)
        }
    }

    // MARK: - WGS84 -> GCJ02
    private static func wgs84ToGcj02(lat: Double, lon: Double) -> (Double, Double) {
        if outOfChina(lat: lat, lon: lon) { return (lat, lon) }
        let a = 6378245.0
        let ee = 0.00669342162296594323
        var dLat = transformLat(x: lon - 105.0, y: lat - 35.0)
        var dLon = transformLon(x: lon - 105.0, y: lat - 35.0)
        let radLat = lat / 180.0 * .pi
        var magic = sin(radLat)
        magic = 1 - ee * magic * magic
        let sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((a * (1 - ee)) / (magic * sqrtMagic) * .pi)
        dLon = (dLon * 180.0) / (a / sqrtMagic * cos(radLat) * .pi)
        return (lat + dLat, lon + dLon)
    }

    private static func outOfChina(lat: Double, lon: Double) -> Bool {
        lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271
    }

    private static func transformLat(x: Double, y: Double) -> Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * .pi) + 20.0 * sin(2.0 * x * .pi)) * 2.0 / 3.0
        ret += (20.0 * sin(y * .pi) + 40.0 * sin(y / 3.0 * .pi)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * .pi) + 320 * sin(y * .pi / 30.0)) * 2.0 / 3.0
        return ret
    }

    private static func transformLon(x: Double, y: Double) -> Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * .pi) + 20.0 * sin(2.0 * x * .pi)) * 2.0 / 3.0
        ret += (20.0 * sin(x * .pi) + 40.0 * sin(x / 3.0 * .pi)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * .pi) + 300.0 * sin(x / 30.0 * .pi)) * 2.0 / 3.0
        return ret
    }
}
