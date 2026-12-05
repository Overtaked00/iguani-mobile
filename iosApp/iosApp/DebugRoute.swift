#if DEBUG
import UIKit
import ComposeApp

/// iGuani local screenshot loop: opens the screen named by IGUANI_DEBUG_ROUTE (see DebugRoute.kt).
/// Debug builds only; Release builds compile this file to nothing.
@MainActor
enum IguaniDebugRoute {
    fileprivate static var applied = false

    /// Before the app gate: skip the sign-in screen like "Continue Without Account".
    static func prepare() {
        DebugRouteKt.debugRoutePrepare()
        DebugRouteKt.debugRouteSeedAddons()
    }

    /// IGUANI_DEBUG_ORIENTATION=landscape|portrait (environment or launch argument): rotate the window scene
    /// without the Simulator UI (simctl has no rotate command). The device itself stays put.
    @available(iOS 16.0, *)
    static func applyOrientation() {
        let key = "IGUANI_DEBUG_ORIENTATION"
        let value = (ProcessInfo.processInfo.environment[key] ?? UserDefaults.standard.string(forKey: key))?.lowercased()
        let mask: UIInterfaceOrientationMask
        switch value {
        case "landscape", "landscaperight": mask = .landscapeRight
        case "landscapeleft": mask = .landscapeLeft
        case "portrait": mask = .portrait
        default: return
        }
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .forEach { scene in
                scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { error in
                    NSLog("IGUANI_DEBUG_ORIENTATION: %@", error.localizedDescription)
                }
            }
    }
}

@available(iOS 16.0, *)
extension AppNavigationCoordinator {
    /// Called once the app is ready: select the tab, then push the route (retrying while data such as
    /// collections loads).
    func applyIguaniDebugRoute() {
        guard !IguaniDebugRoute.applied, let tabName = DebugRouteKt.debugRouteTabName() else { return }
        IguaniDebugRoute.applied = true
        IguaniDebugRoute.applyOrientation()
        let tab = NuvioAppTab.from(kotlinName: tabName) ?? .home
        selectedTab = tab
        guard let spec = DebugRouteKt.debugRouteSpec(), spec.contains(":") || ["downloads", "player"].contains(spec.lowercased()) else {
            return
        }
        pushIguaniDebugRoute(tab: tab, attemptsLeft: 20)
    }

    private func pushIguaniDebugRoute(tab: NuvioAppTab, attemptsLeft: Int) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            guard let self else { return }
            if let route = DebugRouteKt.debugRouteTarget() {
                self.push(route, from: self.coordinator(for: tab), launchSingleTop: true)
            } else if attemptsLeft > 0 {
                self.pushIguaniDebugRoute(tab: tab, attemptsLeft: attemptsLeft - 1)
            } else {
                NSLog("IGUANI_DEBUG_ROUTE: could not resolve %@", DebugRouteKt.debugRouteSpec() ?? "")
            }
        }
    }
}
#endif
