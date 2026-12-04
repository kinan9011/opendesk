import AuthenticationServices
import CryptoKit

/// Sign in with Apple: the system sheet returns an identity token for a nonce the app made.
/// Apple gets the nonce's SHA-256 (hex) and the server gets the nonce itself, so a token cannot
/// stand in for another sign-in (contracts/native.md "Sign in with Apple").
enum AppleSignIn {
    struct Credential: Sendable {
        let idToken: String
        let nonce: String
        /// Apple shares a person's name on their first sign-in only.
        let name: String?
    }

    enum Failure: LocalizedError {
        case cancelled
        case noToken

        var errorDescription: String? {
            switch self {
            case .cancelled: nil
            case .noToken: "Apple didn't send what opendesk needs. Try again."
            }
        }
    }

    /// 64 characters of base64url: what the server accepts as a nonce.
    static func makeNonce() -> String { PKCE.verifier() }

    static func prepare(_ request: ASAuthorizationAppleIDRequest, nonce: String) {
        request.requestedScopes = [.fullName, .email]
        request.nonce = SHA256.hash(data: Data(nonce.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    static func credential(from result: Result<ASAuthorization, Error>, nonce: String) throws -> Credential {
        switch result {
        case let .failure(error):
            if (error as? ASAuthorizationError)?.code == .canceled { throw Failure.cancelled }
            throw error
        case let .success(authorization):
            guard let apple = authorization.credential as? ASAuthorizationAppleIDCredential,
                  let data = apple.identityToken,
                  let token = String(data: data, encoding: .utf8) else { throw Failure.noToken }
            let name = apple.fullName.map { PersonNameComponentsFormatter().string(from: $0).trimmingCharacters(in: .whitespaces) }
            return Credential(idToken: token, nonce: nonce, name: (name ?? "").isEmpty ? nil : name)
        }
    }
}
