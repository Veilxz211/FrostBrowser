import XCTest

final class FlowTests: XCTestCase {
    let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = true
        app.launch()
    }

    func shot(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    func open() -> XCUIElement {
        XCTAssertTrue(app.buttons["try"].waitForExistence(timeout: 20))
        app.buttons["try"].tap()
        let canvas = app.descendants(matching: .any)["canvas"].firstMatch
        XCTAssertTrue(canvas.waitForExistence(timeout: 10))
        sleep(2)
        return canvas
    }

    func at(_ view: XCUIElement, _ x: Double, _ y: Double) -> XCUICoordinate {
        view.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y))
    }

    func testImage() {
        sleep(1)
        shot("1-home")
        let canvas = open()
        shot("2-overlay")
        at(canvas, 0.14, 0.2).press(forDuration: 0.05, thenDragTo: at(canvas, 0.62, 0.44))
        XCTAssertTrue(app.buttons["Udostępnij"].waitForExistence(timeout: 40))
        sleep(12)
        shot("3-image-results")
    }

    func testText() {
        let canvas = open()
        at(canvas, 0.05, 0.518).press(forDuration: 0.05, thenDragTo: at(canvas, 0.5, 0.52))
        XCTAssertTrue(app.buttons["Kopiuj tekst"].waitForExistence(timeout: 40))
        XCTAssertTrue(app.buttons["Szukaj obrazem"].exists)
        sleep(8)
        shot("4-text-results")
    }

    func testLeavingEndsTheSession() {
        _ = open()
        XCUIDevice.shared.press(.home)
        sleep(2)
        app.activate()
        XCTAssertTrue(app.buttons["try"].waitForExistence(timeout: 10))
    }
}
