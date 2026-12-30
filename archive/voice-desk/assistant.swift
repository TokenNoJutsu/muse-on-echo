import Foundation
import FoundationModels

// One process per request. No prompts in argv, files or server logs.
struct Input: Decodable {
    struct Turn: Decodable {
        let question: String
        let answer: String
    }
    let history: [Turn]
    let prompt: String
}

@main
struct LocalAssistant {
    static func main() async {
        guard #available(macOS 26, *) else { exit(2) }
        let model = SystemLanguageModel.default
        guard case .available = model.availability else { exit(2) }
        if CommandLine.arguments.dropFirst().first == "--check" {
            print("Available")
            return
        }
        do {
            let input = try JSONDecoder().decode(Input.self, from: FileHandle.standardInput.readDataToEndOfFile())
            let session = LanguageModelSession(model: model, instructions: """
                You are the local Apple model on a small tabletop display. Speak naturally.                 Keep replies concise, usually one to three sentences and under 65 words.                 Use plain text without markdown. You cannot take actions, open apps, contact                 anyone, access private data or see live information. Never claim you did.                 You are separate from Muse. Prior turns below are conversation context.
                """)
            var context = ""
            for turn in input.history.suffix(3) {
                context += "User: \(turn.question)\nAssistant: \(turn.answer)\n"
            }
            let response = try await session.respond(
                to: context + "User: " + input.prompt,
                options: GenerationOptions(temperature: 0.35, maximumResponseTokens: 220)
            )
            print(response.content)
        } catch LanguageModelSession.GenerationError.exceededContextWindowSize {
            exit(3)
        } catch {
            exit(4)
        }
    }
}
