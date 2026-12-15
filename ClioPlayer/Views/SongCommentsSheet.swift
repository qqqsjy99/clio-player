import SwiftUI

/// 歌曲评论（只读）：网易云热门 + 最新评论，分页加载。
/// 入口位于播放页「更多」菜单 → 社区 → 歌曲评论。
struct SongCommentsSheet: View {
    @EnvironmentObject var appState: AppState
    let song: Song

    @State private var hotComments: [SongComment] = []
    @State private var comments: [SongComment] = []
    @State private var total = 0
    @State private var hasMore = true
    @State private var isLoading = false
    @State private var isLoadingMore = false
    @State private var loadFailed = false
    @State private var resolvedNeteaseId: String?

    private var subtitle: String {
        if isLoading { return "加载中…" }
        if resolvedNeteaseId == nil && !loadFailed { return "该曲目暂无网易云评论" }
        return total > 0 ? "共 \(total) 条网易云评论" : "暂无评论"
    }

    var body: some View {
        ClioSheetContainer(title: "歌曲评论", subtitle: subtitle) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    if isLoading {
                        loadingState
                    } else if loadFailed {
                        failureState
                    } else if hotComments.isEmpty && comments.isEmpty {
                        emptyState
                    } else {
                        if !hotComments.isEmpty {
                            sectionHeader("热门评论", icon: "flame.fill")
                            ForEach(hotComments) { comment in
                                commentRow(comment)
                            }
                            if !comments.isEmpty {
                                sectionHeader("最新评论", icon: "clock")
                            }
                        }
                        ForEach(Array(comments.enumerated()), id: \.element.id) { index, comment in
                            commentRow(comment)
                                .onAppear {
                                    if index == comments.count - 1 {
                                        Task { await loadMore() }
                                    }
                                }
                        }
                        if isLoadingMore {
                            HStack {
                                Spacer()
                                ProgressView().controlSize(.small)
                                Spacer()
                            }
                            .padding(.vertical, 10)
                        } else if !hasMore && !comments.isEmpty {
                            Text("已经到底啦")
                                .font(.caption)
                                .foregroundStyle(.tertiary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 6)
                .padding(.bottom, 28)
            }
        }
        .clioSheetPresentation(detents: [.large], preferDark: true)
        .task { await loadInitial() }
    }

    // MARK: - 状态

    private var loadingState: some View {
        HStack {
            Spacer()
            VStack(spacing: 10) {
                ProgressView()
                Text("正在加载评论…")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Spacer()
        }
        .padding(.vertical, 60)
    }

    private var failureState: some View {
        VStack(spacing: 12) {
            Image(systemName: "wifi.exclamationmark")
                .font(.system(size: 28))
                .foregroundStyle(.secondary)
            Text("评论加载失败")
                .font(.subheadline.weight(.semibold))
            Button("重试") {
                Task { await loadInitial() }
            }
            .buttonStyle(.borderedProminent)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 56)
    }

    private var emptyState: some View {
        VStack(spacing: 12) {
            Image(systemName: "text.bubble")
                .font(.system(size: 30))
                .foregroundStyle(.secondary)
            Text(resolvedNeteaseId == nil ? "该曲目暂无网易云评论" : "还没有评论")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 60)
    }

    private func sectionHeader(_ title: String, icon: String) -> some View {
        HStack(spacing: 6) {
            Image(systemName: icon)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(appState.effectiveAccentColor)
            Text(title)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(.secondary)
        }
        .padding(.top, 4)
    }

    private func commentRow(_ comment: SongComment) -> some View {
        HStack(alignment: .top, spacing: 10) {
            ClioRemoteImage(urlString: comment.avatarURL, contentMode: .fill, tier: .thumb) {
                Circle().fill(Color.white.opacity(0.10))
            }
            .frame(width: 36, height: 36)
            .clipShape(Circle())

            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
                    Text(comment.nickname)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    if comment.isHot {
                        Text("热门")
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(.orange)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1.5)
                            .background(Color.orange.opacity(0.14), in: Capsule())
                    }
                    Spacer(minLength: 4)
                    Text(relativeTime(comment.timeMs))
                        .font(.system(size: 11))
                        .foregroundStyle(.tertiary)
                }

                Text(comment.content)
                    .font(.system(size: 15))
                    .foregroundStyle(.primary)
                    .fixedSize(horizontal: false, vertical: true)

                if let replyTo = comment.replyTo {
                    Text(replyTo)
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                        .padding(8)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }

                if comment.likedCount > 0 {
                    HStack(spacing: 4) {
                        Spacer()
                        Image(systemName: "hand.thumbsup")
                            .font(.system(size: 11))
                        Text("\(comment.likedCount)")
                            .font(.system(size: 11, weight: .medium))
                    }
                    .foregroundStyle(.tertiary)
                }
            }
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(Color.white.opacity(0.06))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(Color.white.opacity(0.07), lineWidth: 0.6)
        )
    }

    // MARK: - 数据

    @MainActor
    private func loadInitial() async {
        isLoading = true
        loadFailed = false
        hotComments = []
        comments = []
        total = 0
        hasMore = true

        let id = await CloudMusicService.shared.resolveNeteaseSongId(
            for: song,
            cookie: appState.neteaseCookie
        )
        resolvedNeteaseId = id
        guard let id else {
            isLoading = false
            return
        }
        if let page = await CloudMusicService.shared.fetchNeteaseComments(songId: id, offset: 0) {
            hotComments = page.hot
            comments = page.comments
            total = page.total
            hasMore = page.hasMore
        } else {
            loadFailed = true
        }
        isLoading = false
    }

    @MainActor
    private func loadMore() async {
        guard !isLoading, !isLoadingMore, hasMore, let id = resolvedNeteaseId else { return }
        isLoadingMore = true
        if let page = await CloudMusicService.shared.fetchNeteaseComments(songId: id, offset: comments.count) {
            comments.append(contentsOf: page.comments)
            total = max(total, page.total)
            hasMore = page.hasMore && !page.comments.isEmpty
        } else {
            hasMore = false
        }
        isLoadingMore = false
    }

    private func relativeTime(_ milliseconds: Int64) -> String {
        guard milliseconds > 0 else { return "" }
        let date = Date(timeIntervalSince1970: TimeInterval(milliseconds) / 1000)
        let formatter = RelativeDateTimeFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.unitsStyle = .short
        return formatter.localizedString(for: date, relativeTo: Date())
    }
}
