import CoreLocation
import Tauri
import UIKit
import WebKit

private struct CountdownArgs: Decodable {
  let enabled: Bool
  let schedule: String
  let userInitiated: Bool
}

private struct StartArgs: Decodable {
  let channel: Channel
}

final class CompassPlugin: Plugin, CLLocationManagerDelegate {
  private weak var webView: WKWebView?
  private var channel: Channel?
  private var locationManager: CLLocationManager?
  private var bearing: Double?
  private var heading: CLHeading?
  private var lastError: String?

  @objc func countdown(_ invoke: Invoke) throws {
    let args = try invoke.parseArgs(CountdownArgs.self)
    Task { @MainActor in
      PrayerActivity.sync(schedule: args.schedule, enabled: args.enabled, userInitiated: args.userInitiated) { error in
        if let error { invoke.reject(error) } else { invoke.resolve() }
      }
    }
  }

  override func load(webview: WKWebView) {
    DispatchQueue.main.async {
      self.webView = webview
    }
  }

  @objc func start(_ invoke: Invoke) throws {
    let args = try invoke.parseArgs(StartArgs.self)
    DispatchQueue.main.async {
      self.stopSession()
      self.channel = args.channel
      let notifications = NotificationCenter.default
      notifications.addObserver(
        self, selector: #selector(self.enterBackground(_:)), name: UIApplication.didEnterBackgroundNotification,
        object: nil)
      notifications.addObserver(
        self, selector: #selector(self.enterForeground(_:)), name: UIApplication.willEnterForegroundNotification,
        object: nil)
      invoke.resolve()
      if UIApplication.shared.applicationState != .background {
        self.enterForeground()
      }
    }
  }

  @objc func stop(_ invoke: Invoke) {
    DispatchQueue.main.async {
      self.stopSession()
      invoke.resolve()
    }
  }

  private func stopSession() {
    NotificationCenter.default.removeObserver(self, name: UIApplication.didEnterBackgroundNotification, object: nil)
    NotificationCenter.default.removeObserver(self, name: UIApplication.willEnterForegroundNotification, object: nil)
    enterBackground()
    channel = nil
    lastError = nil
  }

  @objc private func enterBackground(_ notification: Notification? = nil) {
    locationManager?.stopUpdatingLocation()
    locationManager?.stopUpdatingHeading()
    locationManager?.delegate = nil
    locationManager = nil
    bearing = nil
    heading = nil
  }

  @objc private func enterForeground(_ notification: Notification? = nil) {
    guard channel != nil, locationManager == nil else { return }
    guard CLLocationManager.headingAvailable() else {
      reportError("Bu cihazda pusula kullanılamıyor.")
      return
    }

    let locationManager = CLLocationManager()
    self.locationManager = locationManager
    locationManager.desiredAccuracy = kCLLocationAccuracyHundredMeters
    locationManager.distanceFilter = 100
    locationManager.headingFilter = 1
    // Core Location delivers the initial authorization state when the delegate is installed.
    locationManager.delegate = self
  }

  @available(iOS 14.0, *)
  func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
    guard manager === locationManager else { return }
    switch manager.authorizationStatus {
    case .notDetermined:
      manager.requestWhenInUseAuthorization()
    case .authorizedWhenInUse, .authorizedAlways:
      manager.startUpdatingLocation()
      manager.startUpdatingHeading()
    case .restricted, .denied:
      enterBackground()
      reportError("Kıbleyi göstermek için Ayarlar’dan konum iznini aç.")
    @unknown default:
      enterBackground()
      reportError("Konum izni durumu belirlenemedi.")
    }
  }

  func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
    guard manager === locationManager,
      let location = locations.last,
      location.horizontalAccuracy >= 0,
      CLLocationCoordinate2DIsValid(location.coordinate)
    else { return }

    bearing = qiblaBearing(from: location.coordinate)
    publishReading()
  }

  func locationManager(_ manager: CLLocationManager, didUpdateHeading newHeading: CLHeading) {
    guard manager === locationManager else { return }
    heading = newHeading
    publishReading()
  }

  func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
    guard manager === locationManager else { return }
    if let locationError = error as? CLError {
      switch locationError.code {
      case .locationUnknown:
        return
      case .denied:
        enterBackground()
        reportError("Kıbleyi göstermek için Ayarlar’dan konum iznini aç.")
        return
      default:
        break
      }
    }
    enterBackground()
    reportError("Cihazın konumu alınamadı.")
  }

  private func publishReading() {
    guard let heading, let bearing else { return }
    guard heading.headingAccuracy >= 0, heading.trueHeading >= 0, heading.trueHeading.isFinite else {
      reportError("Gerçek kuzey ölçülemiyor. Telefonu düz tutup metal eşyalardan uzaklaş.")
      return
    }

    // The compass heading uses the top of the phone in portrait as its reference.
    // Offset it to match the top of the rendered interface, including when rotation is locked.
    let offset: Double
    switch webView?.window?.windowScene?.interfaceOrientation {
    case .landscapeLeft: offset = -90
    case .landscapeRight: offset = 90
    case .portraitUpsideDown: offset = 180
    default: offset = 0
    }
    lastError = nil
    let reading: JsonObject = ["heading": normalizedDegrees(heading.trueHeading + offset), "bearing": bearing]
    channel?.send(reading)
  }

  private func reportError(_ message: String) {
    guard lastError != message else { return }
    lastError = message
    let payload: JsonObject = ["error": message]
    channel?.send(payload)
  }

  private func qiblaBearing(from coordinate: CLLocationCoordinate2D) -> Double {
    let radiansPerDegree = Double.pi / 180
    let latitude = coordinate.latitude * radiansPerDegree
    let kaabaLatitude = 21.4225 * radiansPerDegree
    let longitudeDifference = (39.8262 - coordinate.longitude) * radiansPerDegree
    let east = sin(longitudeDifference) * cos(kaabaLatitude)
    let north = cos(latitude) * sin(kaabaLatitude)
      - sin(latitude) * cos(kaabaLatitude) * cos(longitudeDifference)
    return normalizedDegrees(atan2(east, north) / radiansPerDegree)
  }

  private func normalizedDegrees(_ degrees: Double) -> Double {
    (degrees.truncatingRemainder(dividingBy: 360) + 360).truncatingRemainder(dividingBy: 360)
  }
}

@_cdecl("init_plugin_compass")
public func initPlugin() -> Plugin {
  CompassPlugin()
}
