import Foundation
import XCTest
@testable import ExaCore

final class CoreTests: XCTestCase {
    func testSSEDecoderJoinsDataLinesAndSkipsComments() {
        var decoder = SSEDecoder()
        let lines = [": ping", "event: message", "data: {\"a\":", "data: 1}", "", "data: [DONE]", ""]
        let events = lines.compactMap { decoder.feed($0) }
        XCTAssertEqual(events, [SSEEvent(event: "message", data: "{\"a\":\n1}"), SSEEvent(data: "[DONE]")])
    }

    func testJSONRoundTripsIntegersWithoutFraction() {
        let body: JSON = ["n": 20, "x": 0.5, "s": "a/b", "ok": true, "none": nil]
        XCTAssertEqual(body.text, #"{"n":20,"none":null,"ok":true,"s":"a/b","x":0.5}"#)
        XCTAssertEqual(JSON.parse(body.text), body)
    }

}
