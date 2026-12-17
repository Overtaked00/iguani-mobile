import ComposeApp
import SwiftUI
import UIKit

/// iGuani: the iPhone app running on a Mac (PlayCover, or Apple's own "iPad apps on Mac"). PlayCover can report an
/// iPad model, so AppKit being loaded in the process is checked too: it is only there on a Mac.
let iguaniRunsOnMac: Bool = {
    if ProcessInfo.processInfo.isiOSAppOnMac || ProcessInfo.processInfo.isMacCatalystApp { return true }
    return NSClassFromString("NSApplication") != nil
}()

// MARK: - Floating window (system Picture-in-Picture) button

enum PlayerPictureInPictureRegistration {
    static func register() {
        PlayerPictureInPictureRegistry.shared.register(handler: PlayerPictureInPictureHandlerImpl())
    }
}

final class PlayerPictureInPictureHandlerImpl: NSObject, PlayerPictureInPictureHandler {
    func isAvailable() -> Bool {
        MPVPlayerViewController.current?.canStartPictureInPictureFromButton == true
    }

    func start() -> Bool {
        MPVPlayerViewController.current?.startPictureInPictureFromButton() == true
    }
}

// MARK: - Mini player (Mac)

@available(iOS 16.0, *)
extension AppNavigationCoordinator {
    /// On a Mac the player is hosted above the tabs so it can become the corner mini player. The iPhone and iPad
    /// keep the player as a normal page.
    static var hostsPlayerAboveTabs: Bool { iguaniRunsOnMac }

    func openHostedPlayer(_ route: AppRoute, origin: TabNavigationCoordinator?) {
        let previous = hostedPlayer
        hostedPlayerOrigin = origin ?? coordinator(for: selectedTab)
        hostedPlayer = RouteWrapper(route: route)
        setPlayerMinimized(false)
        if let previous { AppKt.disposeRoute(route: previous.route) }
    }

    func closeHostedPlayer() {
        guard let previous = hostedPlayer else { return }
        hostedPlayer = nil
        setPlayerMinimized(false)
        AppKt.disposeRoute(route: previous.route)
    }

    func minimizePlayer() {
        guard hostedPlayer != nil else { return }
        setPlayerMinimized(true)
    }

    func expandPlayer() {
        guard hostedPlayer != nil else { return }
        setPlayerMinimized(false)
    }

    private func setPlayerMinimized(_ minimized: Bool) {
        isPlayerMinimized = minimized
        PlayerHostBridge.shared.updateMinimized(minimized: minimized)
    }

    /// The player asked to open another page (not another video): show it, with the player as the mini player.
    func pushFromHostedPlayer(_ route: AppRoute, launchSingleTop: Bool) {
        if route is PlayerRoute {
            openHostedPlayer(route, origin: hostedPlayerOrigin)
            return
        }
        minimizePlayer()
        push(route, from: hostedPlayerOrigin ?? coordinator(for: selectedTab), launchSingleTop: launchSingleTop)
    }

    func replaceFromHostedPlayer(_ route: AppRoute) {
        if route is PlayerRoute {
            openHostedPlayer(route, origin: hostedPlayerOrigin)
            return
        }
        closeHostedPlayer()
        push(route, from: hostedPlayerOrigin ?? coordinator(for: selectedTab), launchSingleTop: false)
    }
}

/// The open player, above the tabs: full window, or the mini player in the bottom-right corner. It is the same
/// player in both sizes (only its frame changes), so the stream keeps playing without reloading.
@available(iOS 16.0, *)
struct HostedPlayerLayer: View {
    @ObservedObject var appCoordinator: AppNavigationCoordinator

    var body: some View {
        GeometryReader { geometry in
            if let wrapper = appCoordinator.hostedPlayer {
                let mini = appCoordinator.isPlayerMinimized
                let size = geometry.size
                let miniWidth = min(420, max(280, size.width * 0.3))
                let miniHeight = miniWidth * 9 / 16
                let margin: CGFloat = 24
                ZStack(alignment: .topLeading) {
                    HostedPlayerComposeView(route: wrapper.route, appCoordinator: appCoordinator)
                        .id(wrapper.id)
                    if mini {
                        MiniPlayerChrome(
                            onExpand: { appCoordinator.expandPlayer() },
                            onClose: { appCoordinator.closeHostedPlayer() }
                        )
                    }
                }
                .frame(width: mini ? miniWidth : size.width, height: mini ? miniHeight : size.height)
                .background(Color.black)
                .clipShape(RoundedRectangle(cornerRadius: mini ? 14 : 0, style: .continuous))
                .shadow(color: .black.opacity(mini ? 0.5 : 0), radius: mini ? 18 : 0)
                .position(
                    x: mini ? size.width - miniWidth / 2 - margin : size.width / 2,
                    y: mini ? size.height - miniHeight / 2 - margin : size.height / 2
                )
                .animation(.easeInOut(duration: 0.22), value: mini)
            }
        }
        .ignoresSafeArea(.all)
    }
}

/// Over the mini player: click anywhere to make it full size again, X to close it.
@available(iOS 16.0, *)
private struct MiniPlayerChrome: View {
    let onExpand: () -> Void
    let onClose: () -> Void

    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.black.opacity(0.001)
                .contentShape(Rectangle())
                .onTapGesture(perform: onExpand)
            HStack {
                chromeButton(systemImage: "arrow.up.left.and.arrow.down.right", label: "Full screen", action: onExpand)
                Spacer()
                chromeButton(systemImage: "xmark", label: "Close player", action: onClose)
            }
            .padding(8)
        }
    }

    private func chromeButton(systemImage: String, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 13, weight: .bold))
                .foregroundColor(.white)
                .frame(width: 30, height: 30)
                .background(Circle().fill(Color.black.opacity(0.6)))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

@available(iOS 16.0, *)
private struct HostedPlayerComposeView: UIViewControllerRepresentable {
    let route: AppRoute
    let appCoordinator: AppNavigationCoordinator

    func makeUIViewController(context: Context) -> UIViewController {
        let verticalBar = VerticalBar()
        let hinge = Hinge()
        let controller = MainViewControllerKt.ScreenViewController(
            route: route,
            onNavigate: { newRoute, launchSingleTop in
                appCoordinator.pushFromHostedPlayer(newRoute, launchSingleTop: launchSingleTop.boolValue)
            },
            onGoBack: {
                appCoordinator.closeHostedPlayer()
            },
            onReplace: { newRoute in
                appCoordinator.replaceFromHostedPlayer(newRoute)
            },
            onActivate: { tabName in
                appCoordinator.activateTab(named: tabName)
            },
            appGateController: appCoordinator.appGateController,
            verticalBar: verticalBar,
            hinge: hinge
        )
        return NuvioComposeHost.wrap(
            controller,
            disablesInteractiveContentPopGesture: true,
            verticalBar: verticalBar,
            hinge: hinge
        )
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
