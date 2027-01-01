import UIKit

enum Search: Equatable {
    case image(UIImage)
    case text(String)

    var request: URLRequest? {
        switch self {
        case let .image(image): Self.lens(image)
        case let .text(text): Self.google(text)
        }
    }

    static func google(_ text: String) -> URLRequest? {
        var parts = URLComponents(string: "https://www.google.com/search")
        let query = text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        parts?.queryItems = [URLQueryItem(name: "q", value: String(query.prefix(1500)))]
        // URLComponents leaves "+" alone, which Google would read as a space.
        let encoded = parts?.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        parts?.percentEncodedQuery = encoded
        return parts?.url.map { URLRequest(url: $0) }
    }

    /// Google Lens takes the picture as an uploaded form and answers with its results page.
    static func lens(_ image: UIImage) -> URLRequest? {
        let longest = max(image.size.width, image.size.height) * image.scale
        guard longest > 0 else { return nil }
        let scale = min(1, 1200 / longest) * image.scale
        let size = CGSize(width: max(1, (image.size.width * scale).rounded()), height: max(1, (image.size.height * scale).rounded()))
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let jpeg = UIGraphicsImageRenderer(size: size, format: format)
            .jpegData(withCompressionQuality: 0.88) { _ in image.draw(in: CGRect(origin: .zero, size: size)) }

        let stamp = Int(Date().timeIntervalSince1970 * 1000)
        guard let url = URL(string: "https://lens.google.com/v3/upload?ep=ccm&s=&st=\(stamp)") else { return nil }
        let boundary = "zakresl-\(UUID().uuidString)"
        var body = Data()
        body.append(Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"encoded_image\"; filename=\"image.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n".utf8))
        body.append(jpeg)
        body.append(Data("\r\n--\(boundary)\r\nContent-Disposition: form-data; name=\"processed_image_dimensions\"\r\n\r\n\(Int(size.width)),\(Int(size.height))\r\n--\(boundary)--\r\n".utf8))

        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        request.httpBody = body
        return request
    }
}
