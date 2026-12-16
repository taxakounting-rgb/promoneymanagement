import XCTest
@testable import ProMoney

final class ConfigTests: XCTestCase {
    func testOnlyPublicKeysAreConfigured() {
        // The app bundle must never contain a service-role key.
        let info = Bundle.main.infoDictionary ?? [:]
        XCTAssertNil(info["SupabaseServiceRoleKey"])
        XCTAssertFalse((info["SupabaseAnonKey"] as? String ?? "").contains("service_role"))
    }

    func testErrorCodesMapToMessages() {
        XCTAssertEqual(ErrorText.message(for: "weak_password"), "Password must be at least 8 characters.")
        XCTAssertEqual(ErrorText.message(for: "something_new"), ErrorText.message(for: "generic"))
    }
}
