import Foundation

enum BuildSecrets {
    // Replaced during GitHub Actions build with secrets.SEYYEDVPN_PEPPER
    static let transportPepper = "OPEN_SOURCE_DEV_PEPPER"
    static let versionName = "4.2.0"
    static let versionCode = 420
}
