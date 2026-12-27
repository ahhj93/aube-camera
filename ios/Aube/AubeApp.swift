import AVKit
import AubeKit
import UIKit

// Entry point required by Xcode. The app itself is written in Kotlin, in ../shared.

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(
        _ application: UIApplication, configurationForConnecting session: UISceneSession, options: UIScene.ConnectionOptions
    ) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = SceneDelegate.self
        return configuration
    }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    private let root = RootViewController()

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let scene = scene as? UIWindowScene else { return }
        let window = UIWindow(windowScene: scene)
        window.rootViewController = root
        window.makeKeyAndVisible()
        self.window = window
    }

    func sceneDidBecomeActive(_ scene: UIScene) { root.app.resume() }
    func sceneWillResignActive(_ scene: UIScene) { root.app.pause() }
}

/// Full-screen host of the Kotlin view controller. Holds what cannot be overridden from Kotlin.
final class RootViewController: UIViewController {
    let app = AubeKit.AubeApp()

    override func viewDidLoad() {
        super.viewDidLoad()
        let child = app.controller
        addChild(child)
        child.view.frame = view.bounds
        child.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(child.view)
        child.didMove(toParent: self)

        // Volume buttons and Camera Control release the shutter.
        if #available(iOS 17.2, *) {
            let shutter: (AVCaptureEvent) -> Void = { [app] event in
                switch event.phase {
                case .began: app.shutter(down: true)
                case .ended, .cancelled: app.shutter(down: false)
                @unknown default: break
                }
            }
            view.addInteraction(AVCaptureEventInteraction(primary: shutter, secondary: shutter))
        }
    }

    override var prefersStatusBarHidden: Bool { true }
    override var prefersHomeIndicatorAutoHidden: Bool { true }
    override var preferredScreenEdgesDeferringSystemGestures: UIRectEdge { .all }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .landscape }
}
