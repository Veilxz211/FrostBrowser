import XCTest
@testable import Zakresl

final class SelectionTests: XCTestCase {
    let bounds = CGRect(x: 0, y: 0, width: 400, height: 800)
    let words = [
        Word(text: "Tokyo", line: 0, rect: CGRect(x: 20, y: 400, width: 60, height: 20)),
        Word(text: "Tower", line: 0, rect: CGRect(x: 90, y: 400, width: 60, height: 20)),
        Word(text: "Minato", line: 1, rect: CGRect(x: 20, y: 430, width: 70, height: 20)),
    ]

    func resolve(_ stroke: [CGPoint], object: CGRect? = nil) -> Selection? {
        SelectionResolver.resolve(stroke: stroke, words: words, object: { _ in object }, bounds: bounds)
    }

    func testTapPicksWord() {
        XCTAssertEqual(resolve([CGPoint(x: 100, y: 410)])?.text, "Tower")
        XCTAssertEqual(resolve([CGPoint(x: 100, y: 410)])?.kind, .text)
    }

    func testTapPicksObjectElseSquare() {
        let object = CGRect(x: 50, y: 100, width: 120, height: 90)
        XCTAssertEqual(resolve([CGPoint(x: 90, y: 120)], object: object)?.rect, object)
        XCTAssertEqual(resolve([CGPoint(x: 5, y: 120)])?.rect, CGRect(x: 0, y: 30, width: 95, height: 180))
    }

    func testFastHighlightCatchesEveryWord() {
        let s = resolve([CGPoint(x: 15, y: 410), CGPoint(x: 160, y: 412)])
        XCTAssertEqual(s?.text, "Tokyo Tower")
        XCTAssertEqual(s?.kind, .text)
    }

    func testCircleAroundPictureIsImage() {
        let s = resolve([CGPoint(x: 100, y: 100), CGPoint(x: 250, y: 180), CGPoint(x: 120, y: 260)])
        XCTAssertEqual(s, Selection(kind: .image, rect: CGRect(x: 100, y: 100, width: 150, height: 160), text: ""))
    }

    func testCircleAroundTextIsText() {
        let s = resolve([CGPoint(x: 15, y: 395), CGPoint(x: 155, y: 400), CGPoint(x: 80, y: 455)])
        XCTAssertEqual(s?.kind, .text)
        XCTAssertEqual(s?.text, "Tokyo Tower\nMinato")
    }

    func testCornerCannotCrossOverOrLeave() {
        let r = CGRect(x: 100, y: 100, width: 100, height: 100)
        XCTAssertEqual(SelectionResolver.drag(.topLeft, of: r, to: CGPoint(x: 500, y: 500), bounds: bounds),
                       CGRect(x: 172, y: 180, width: 28, height: 20))
        XCTAssertEqual(SelectionResolver.drag(.bottomRight, of: r, to: CGPoint(x: 999, y: 999), bounds: bounds),
                       CGRect(x: 100, y: 100, width: 300, height: 700))
    }

    func testLayoutRoundTrip() {
        let layout = ImageLayout(image: CGSize(width: 100, height: 100), container: CGSize(width: 400, height: 800))
        XCTAssertEqual(layout.rect, CGRect(x: 0, y: 200, width: 400, height: 400))
        let r = CGRect(x: 0.25, y: 0.5, width: 0.25, height: 0.25)
        XCTAssertEqual(layout.toImage(layout.toScreen(r)), r)
    }

    func testGoogleQueryIsEscaped() {
        XCTAssertEqual(Search.google("C++ &\nżółw")?.url?.absoluteString,
                       "https://www.google.com/search?q=C%2B%2B%20%26%20%C5%BC%C3%B3%C5%82w")
    }
}
