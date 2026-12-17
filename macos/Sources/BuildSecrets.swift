import Foundation

enum BuildSecrets {
    // Replaced during GitHub Actions build with secrets.SEYYEDVPN_PEPPER
    static let transportPepper = "OPEN_SOURCE_DEV_PEPPER"
    static let versionName = "4.3.3"
    static let versionCode = 433
}
