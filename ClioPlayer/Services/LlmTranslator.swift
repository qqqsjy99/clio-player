import Foundation

actor LlmTranslator {
    static let shared = LlmTranslator()
    private var memoryCache: [String: String] = [:]

    func translateLyrics(_ lines: [LyricLine], songId: String, settings: AuraSettings) async -> [LyricLine] {
        guard settings.llmEnabled, !settings.llmApiKey.isEmpty, !lines.isEmpty else {
            return lines
        }

        let cleanBase = settings.llmBaseUrl.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !cleanBase.isEmpty else { return lines }

        let numberedText = lines.enumerated()
            .map { "\($0.offset)| \($0.element.text)" }
            .joined(separator: "\n")

        let userPrompt = """
        请将以下歌词逐行翻译为\(settings.llmTargetLanguage)。
        严格按每行「序号| 译文」格式输出，不要合并或遗漏任何行，不要附加多余解释：
        \(numberedText)
        """

        let translatedRaw: String?
        if settings.llmProvider == "anthropic" {
            translatedRaw = await callAnthropic(
                baseUrl: cleanBase,
                apiKey: settings.llmApiKey,
                model: settings.llmModel,
                systemPrompt: settings.llmSystemPrompt,
                userPrompt: userPrompt
            )
        } else {
            translatedRaw = await callOpenAI(
                baseUrl: cleanBase,
                apiKey: settings.llmApiKey,
                model: settings.llmModel,
                systemPrompt: settings.llmSystemPrompt,
                userPrompt: userPrompt
            )
        }

        guard let raw = translatedRaw, !raw.isEmpty else { return lines }
        memoryCache[songId] = raw

        var map: [Int: String] = [:]
        for line in raw.components(separatedBy: .newlines) {
            let parts = line.split(separator: "|", maxSplits: 1)
            if parts.count == 2, let idx = Int(parts[0].trimmingCharacters(in: .whitespaces)) {
                map[idx] = String(parts[1]).trimmingCharacters(in: .whitespaces)
            }
        }

        return lines.enumerated().map { idx, item in
            let trans = map[idx] ?? item.translation
            return LyricLine(
                timeMs: item.timeMs,
                durationMs: item.durationMs,
                text: item.text,
                translation: trans,
                words: item.words
            )
        }
    }

    func fetchModels(baseUrl: String, apiKey: String) async -> [String] {
        let cleanBase = baseUrl.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let url = URL(string: "\(cleanBase)/models") else { return [] }
        var req = URLRequest(url: url)
        req.timeoutInterval = 10
        if !apiKey.isEmpty {
            req.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
        }
        guard let (data, _) = try? await URLSession.shared.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = json["data"] as? [[String: Any]] else { return [] }
        return list.compactMap { $0["id"] as? String }.sorted()
    }

    func cachedCount() -> Int { memoryCache.count }
    func clearCache() { memoryCache.removeAll() }

    private func callOpenAI(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ) async -> String? {
        guard let url = URL(string: "\(baseUrl)/chat/completions") else { return nil }
        let body: [String: Any] = [
            "model": model,
            "temperature": 0.3,
            "messages": [
                ["role": "system", "content": systemPrompt],
                ["role": "user", "content": userPrompt]
            ]
        ]
        guard let bodyData = try? JSONSerialization.data(withJSONObject: body) else { return nil }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 25
        req.httpBody = bodyData
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")

        guard let (data, _) = try? await URLSession.shared.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let choices = json["choices"] as? [[String: Any]],
              let msg = choices.first?["message"] as? [String: Any],
              let content = msg["content"] as? String else { return nil }
        return content
    }

    private func callAnthropic(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ) async -> String? {
        guard let url = URL(string: "\(baseUrl)/messages") else { return nil }
        let body: [String: Any] = [
            "model": model,
            "max_tokens": 2048,
            "system": systemPrompt,
            "messages": [
                ["role": "user", "content": userPrompt]
            ]
        ]
        guard let bodyData = try? JSONSerialization.data(withJSONObject: body) else { return nil }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 25
        req.httpBody = bodyData
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(apiKey, forHTTPHeaderField: "x-api-key")
        req.setValue("2023-06-01", forHTTPHeaderField: "anthropic-version")

        guard let (data, _) = try? await URLSession.shared.data(for: req),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let content = json["content"] as? [[String: Any]],
              let text = content.first?["text"] as? String else { return nil }
        return text
    }
}
