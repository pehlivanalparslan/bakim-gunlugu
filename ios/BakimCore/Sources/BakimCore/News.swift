import Foundation
import Observation

public struct NewsItem: Decodable, Equatable, Sendable, Identifiable {
    /// `world`, `research` veya `post`.
    public let kind, title, url, source: String
    /// Bilinmiyorsa nil.
    public let lang: String?
    public let at: String
    public let video: Bool
    public var id: String { url }

    /// Kaynak, tarih ve dil. Yayının yalnız listeye eklendiği gün bilinir.
    public var about: String {
        [source, kind == "world" ? formatDateTime(at) : formatDayMonth(turkeyDay(date(at))),
         kind == "research" ? nil : lang.map(languageName), video ? tr("video") : nil].compactMap { $0 }.joined(separator: " · ")
    }
}

public struct Creator: Decodable, Equatable, Sendable, Identifiable {
    public struct Link: Decodable, Equatable, Sendable, Identifiable {
        public let kind, url: String
        public var id: String { url }

        public var label: String {
            switch kind {
            case "blog": "Blog"
            case "youtube": "YouTube"
            case "instagram": "Instagram"
            case "tiktok": "TikTok"
            case "facebook": "Facebook"
            default: tr("Bağlantı")
            }
        }
    }

    public let id, name, lang: String
    public let topics: [String]
    public let links: [Link]

    public var about: String { ([languageName(lang)] + topics.compactMap(topicName)).joined(separator: " · ") }
}

/// contract/openapi.yaml, NewsView.
public struct NewsView: Decodable, Equatable, Sendable {
    /// `none`, `test` veya `live`.
    public let service: String
    public let youtube: Bool
    public let items: [NewsItem]
    /// Kaynağı yanıt vermeyen türler.
    public let failed: [String]
    public let creators: [Creator]

    public func items(_ kind: String, lang: String? = nil) -> [NewsItem] { items.filter { $0.kind == kind && (lang == nil || $0.lang == lang) } }

    /// Başlıkların dilleri; uygulamanın dili başta.
    public func languages(_ kind: String) -> [String] {
        Set(items(kind).compactMap(\.lang)).sorted {
            ($0 != Language.code ? 1 : 0, languageName($0)) < ($1 != Language.code ? 1 : 0, languageName($1))
        }
    }
}

private func topicName(_ topic: String) -> String? {
    switch topic {
    case "daily": tr("günlük yaşam")
    case "technology": tr("teknoloji")
    case "sport": tr("spor")
    case "food": tr("beslenme")
    case "advocacy": tr("hak savunuculuğu")
    case "podcast": tr("podcast")
    default: nil
    }
}

public func languageName(_ code: String) -> String { Locale(identifier: Language.code).localizedString(forLanguageCode: code) ?? code }

/// Haberler günlükteki kayıtlardan ayrıdır; dışarıya kayıt gönderilmez.
@MainActor @Observable
public final class NewsModel {
    public let day: DayModel
    public private(set) var opened = false
    public private(set) var failure: String?
    private var loaded: (who: String?, view: NewsView)?

    public init(day: DayModel) { self.day = day }

    /// Örnek sunucunun uydurma başlıkları kişisel günlükte görünmez.
    public var view: NewsView? { loaded.flatMap { $0.who == day.who ? $0.view : nil } }

    public func open() { opened = true }
    public func leave() { opened = false }

    public func load() async {
        let who = day.who
        failure = nil
        do {
            let view = try await day.request { try await $0.news() }
            guard who == day.who, !Task.isCancelled else { return }
            loaded = (who, view)
        } catch let error as DiaryError {
            guard who == day.who, !Task.isCancelled else { return }
            // Giriş Bakım sekmesinde istenir.
            if error.problem == .other { failure = error.message } else { opened = false }
        } catch {}
    }
}
