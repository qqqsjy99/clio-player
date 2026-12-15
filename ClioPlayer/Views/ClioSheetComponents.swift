import SwiftUI

// MARK: - 统一大圆角磨砂弹窗修饰器（1:1 对齐 Android OverlayBottomSheet 28-30pt 大圆角）

struct ClioSheetPresentationModifier: ViewModifier {
    var detents: Set<PresentationDetent> = [.large]
    var preferDark: Bool = false

    func body(content: Content) -> some View {
        let base = content
            .presentationDetents(detents)
            .presentationDragIndicator(.visible)
        if #available(iOS 16.4, *) {
            base
                .presentationCornerRadius(30)
                .presentationBackground(.ultraThinMaterial)
                .preferredColorScheme(preferDark ? .dark : nil)
        } else {
            base
                .preferredColorScheme(preferDark ? .dark : nil)
        }
    }
}

extension View {
    func clioSheetPresentation(
        detents: Set<PresentationDetent> = [.large],
        preferDark: Bool = false
    ) -> some View {
        modifier(ClioSheetPresentationModifier(detents: detents, preferDark: preferDark))
    }
}

// MARK: - 弹窗主容器（毛玻璃底色 + 大圆角顶部栏）

struct ClioSheetContainer<HeaderTrailing: View, Content: View>: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    let title: String?
    let subtitle: String?
    let showCloseButton: Bool
    @ViewBuilder let headerTrailing: () -> HeaderTrailing
    @ViewBuilder let content: () -> Content

    init(
        title: String? = nil,
        subtitle: String? = nil,
        showCloseButton: Bool = true,
        @ViewBuilder headerTrailing: @escaping () -> HeaderTrailing = { EmptyView() },
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.title = title
        self.subtitle = subtitle
        self.showCloseButton = showCloseButton
        self.headerTrailing = headerTrailing
        self.content = content
    }

    var body: some View {
        ZStack {
            // 柔和通透底色，避免默认白底/死灰底
            (colorScheme == .dark
                ? Color(red: 0.08, green: 0.09, blue: 0.12).opacity(0.76)
                : Color(uiColor: .systemGroupedBackground).opacity(0.84))
                .ignoresSafeArea()

            VStack(spacing: 0) {
                if title != nil || showCloseButton {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            if let title {
                                Text(title)
                                    .font(.system(size: 18, weight: .bold))
                                    .foregroundStyle(.primary)
                            }
                            if let subtitle, !subtitle.isEmpty {
                                Text(subtitle)
                                    .font(.system(size: 12))
                                    .foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        headerTrailing()
                        if showCloseButton {
                            Button {
                                dismiss()
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundStyle(.secondary)
                                    .frame(width: 32, height: 32)
                                    .background(
                                        Circle()
                                            .fill(colorScheme == .dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06))
                                    )
                            }
                            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.90))
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 18)
                    .padding(.bottom, 10)
                }

                content()
            }
        }
    }
}

// MARK: - 弹窗内歌曲头部卡片（24pt 圆角 + 58×58 封面 16pt 圆角 + 红心收藏）

struct ClioSheetSongHeader: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.colorScheme) private var colorScheme
    let song: Song
    var badgeText: String? = nil

    var body: some View {
        let isFav = appState.isFavorite(song)
        let cardBg = colorScheme == .dark ? Color.white.opacity(0.09) : Color.white.opacity(0.88)
        let border = colorScheme == .dark ? Color.white.opacity(0.14) : Color.black.opacity(0.06)

        HStack(spacing: 14) {
            CoverArtworkView(urlString: song.artworkURL, size: 58, cornerRadius: 16)

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(song.title)
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    if song.isVip {
                        Text("VIP")
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 2)
                            .background(Color.orange, in: Capsule())
                    }
                }

                let meta = [song.artist, song.album].filter { !$0.isEmpty }.joined(separator: " · ")
                Text(meta.isEmpty ? song.provider.displayName : meta)
                    .font(.system(size: 13))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)

                HStack(spacing: 6) {
                    let readableAccent = appState.readableAccentColor(for: colorScheme)
                    Text(song.provider.displayName)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(readableAccent)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2.5)
                        .background(readableAccent.opacity(colorScheme == .dark ? 0.18 : 0.14), in: Capsule())

                    if let badge = badgeText, !badge.isEmpty {
                        Text(badge)
                            .font(.system(size: 10, weight: .medium))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2.5)
                            .background(
                                Capsule().fill(colorScheme == .dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06))
                            )
                    }
                }
            }

            Spacer(minLength: 4)

            Button {
                ClioHaptics.light()
                appState.toggleFavorite(song)
            } label: {
                Image(systemName: isFav ? "heart.fill" : "heart")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(isFav ? Color.red : Color.primary.opacity(0.75))
                    .frame(width: 42, height: 42)
                    .background(
                        Circle()
                            .fill(isFav ? Color.red.opacity(0.14) : (colorScheme == .dark ? Color.white.opacity(0.08) : Color.black.opacity(0.05)))
                    )
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.88))
        }
        .padding(14)
        .background(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(cardBg)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .strokeBorder(border, lineWidth: 0.6)
        )
    }
}

// MARK: - 弹窗分组大圆角卡片（22pt 圆角）

struct ClioSheetCardGroup<Content: View>: View {
    @Environment(\.colorScheme) private var colorScheme
    var title: String? = nil
    @ViewBuilder let content: () -> Content

    var body: some View {
        let cardBg = colorScheme == .dark ? Color.white.opacity(0.08) : Color.white.opacity(0.88)
        let border = colorScheme == .dark ? Color.white.opacity(0.12) : Color.black.opacity(0.06)

        VStack(alignment: .leading, spacing: 8) {
            if let title, !title.isEmpty {
                Text(title)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .padding(.leading, 8)
            }
            VStack(spacing: 0) {
                content()
            }
            .background(
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .fill(cardBg)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .strokeBorder(border, lineWidth: 0.6)
            )
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
        }
    }
}

struct ClioSheetDivider: View {
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        Rectangle()
            .fill(colorScheme == .dark ? Color.white.opacity(0.08) : Color.black.opacity(0.06))
            .frame(height: 0.5)
            .padding(.leading, 56)
    }
}

// MARK: - 弹窗操作行（图标胶囊底板 + 标题/副标题 + 右侧值或箭头）

struct ClioSheetActionRow<Trailing: View>: View {
    @Environment(\.colorScheme) private var colorScheme
    let icon: String
    let title: String
    var subtitle: String? = nil
    var tint: Color = .accentColor
    var destructive: Bool = false
    var showChevron: Bool = false
    @ViewBuilder let trailing: () -> Trailing
    var action: (() -> Void)? = nil

    init(
        icon: String,
        title: String,
        subtitle: String? = nil,
        tint: Color = .accentColor,
        destructive: Bool = false,
        showChevron: Bool = false,
        @ViewBuilder trailing: @escaping () -> Trailing,
        action: (() -> Void)? = nil
    ) {
        self.icon = icon
        self.title = title
        self.subtitle = subtitle
        self.tint = tint
        self.destructive = destructive
        self.showChevron = showChevron
        self.trailing = trailing
        self.action = action
    }

    var body: some View {
        let fg: Color = destructive ? .red : .primary
        let iconColor: Color = destructive ? .red : tint

        let rowContent = HStack(spacing: 14) {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .regular))
                .foregroundStyle(destructive ? Color.red : Color.primary.opacity(0.84))
                .frame(width: 26, alignment: .center)

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(fg)
                    .lineLimit(1)
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 8)

            trailing()

            if showChevron {
                Image(systemName: "chevron.right")
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 13)
        .contentShape(Rectangle())

        if let action {
            Button(action: action) {
                rowContent
            }
            .buttonStyle(.plain)
        } else {
            rowContent
        }
    }
}

extension ClioSheetActionRow where Trailing == EmptyView {
    init(
        icon: String,
        title: String,
        subtitle: String? = nil,
        tint: Color = .accentColor,
        destructive: Bool = false,
        showChevron: Bool = false,
        action: (() -> Void)? = nil
    ) {
        self.init(
            icon: icon,
            title: title,
            subtitle: subtitle,
            tint: tint,
            destructive: destructive,
            showChevron: showChevron,
            trailing: { EmptyView() },
            action: action
        )
    }
}

// MARK: - 快捷操作圆角方块（用于弹窗顶部 4 格）

struct ClioQuickActionTile: View {
    @Environment(\.colorScheme) private var colorScheme
    let icon: String
    let title: String
    var isActive: Bool = false
    var activeColor: Color = .accentColor
    let action: () -> Void

    var body: some View {
        let resolvedActive = activeColor.clioReadableForeground(in: colorScheme)
        let cardBg = isActive
            ? resolvedActive.opacity(colorScheme == .dark ? 0.24 : 0.15)
            : (colorScheme == .dark ? Color.white.opacity(0.08) : Color.white.opacity(0.88))
        let border = isActive
            ? resolvedActive.opacity(0.42)
            : (colorScheme == .dark ? Color.white.opacity(0.12) : Color.black.opacity(0.06))

        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.system(size: 17, weight: .regular))
                    .foregroundStyle(isActive ? resolvedActive : .primary.opacity(0.88))
                Text(title)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(isActive ? resolvedActive : .secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
            .background(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(cardBg)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(border, lineWidth: 0.45)
            )
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.94))
    }
}

// MARK: - 值胶囊标签

struct ClioValuePill: View {
    @Environment(\.colorScheme) private var colorScheme
    let text: String
    var tint: Color = .secondary

    var body: some View {
        let fg: Color = tint == .secondary
            ? .secondary
            : tint.clioReadableForeground(in: colorScheme)
        Text(text)
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(fg)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(
                Capsule()
                    .fill(colorScheme == .dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06))
            )
    }
}

// MARK: - 音频详细信息大圆角卡片弹窗（1:1 复刻 Android AudioInfoDialog.kt）

struct AudioInfoSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    let song: Song
    @ObservedObject var audio: AudioPlayerManager
    @State private var copiedBanner: String?

    private var infoRows: [(label: String, value: String)] {
        let d = audio.currentTrackDetails
        let isPlayingThis = appState.currentSong?.id == song.id
        let sourceText: String = {
            if isPlayingThis && !appState.activeSourceLabel.isEmpty {
                return "\(appState.activeSourceLabel) · \(audio.activeQuality.parenthesizedTitle)"
            }
            return "\(song.provider.displayName) · 默认 \(appState.preferredQuality.displayName)"
        }()

        return [
            ("曲目名称", song.title),
            ("艺术家", song.artist.isEmpty ? "未知艺术家" : song.artist),
            ("所属专辑", song.album.isEmpty ? "未知专辑" : song.album),
            ("曲目时长", song.durationText),
            ("音源平台", song.provider.displayName),
            ("当前音质", sourceText),
            ("编码格式", isPlayingThis ? (d?.formatName ?? "STREAM") : "—"),
            ("采样率", isPlayingThis ? (d.map { "\($0.sampleRateHz) Hz" } ?? "44100 Hz") : "—"),
            ("声道数", isPlayingThis ? (d.map { "\($0.channels) 声道" } ?? "2 声道") : "—"),
            ("比特率", isPlayingThis ? (d.map { "\($0.bitrateKbps) kbps" } ?? "动态码率") : "—"),
            ("文件体积", isPlayingThis ? (d?.fileSizeText ?? "在线流媒体") : (song.isLocal ? "本地音频" : "在线流媒体")),
        ]
    }

    var body: some View {
        ClioSheetContainer(title: "音频详细信息", subtitle: "点击任意行可复制该项内容") {
            ScrollView {
                VStack(spacing: 14) {
                    ClioSheetCardGroup {
                        ForEach(Array(infoRows.enumerated()), id: \.offset) { idx, row in
                            if idx > 0 { ClioSheetDivider() }
                            Button {
                                UIPasteboard.general.string = "\(row.label): \(row.value)"
                                ClioHaptics.light()
                                withAnimation(.spring(response: 0.25, dampingFraction: 0.82)) {
                                    copiedBanner = "已复制「\(row.label)」"
                                }
                                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) {
                                    withAnimation { copiedBanner = nil }
                                }
                            } label: {
                                HStack(alignment: .top, spacing: 12) {
                                    Text(row.label)
                                        .font(.system(size: 13, weight: .medium))
                                        .foregroundStyle(.secondary)
                                        .frame(width: 72, alignment: .leading)
                                    Text(row.value)
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundStyle(.primary)
                                        .multilineTextAlignment(.trailing)
                                        .frame(maxWidth: .infinity, alignment: .trailing)
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    if let copiedBanner {
                        let readableAccent = appState.readableAccentColor(for: colorScheme)
                        Text(copiedBanner)
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(readableAccent)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 6)
                            .background(readableAccent.opacity(colorScheme == .dark ? 0.18 : 0.14), in: Capsule())
                            .transition(.opacity.combined(with: .scale(scale: 0.92)))
                    }

                    HStack(spacing: 12) {
                        Button {
                            let all = infoRows.map { "\($0.label): \($0.value)" }.joined(separator: "\n")
                            UIPasteboard.general.string = all
                            ClioHaptics.medium()
                            withAnimation { copiedBanner = "已复制全部音频信息" }
                            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) {
                                withAnimation { copiedBanner = nil }
                            }
                        } label: {
                            Text("全部复制")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(.primary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(
                                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                                        .fill(colorScheme == .dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06))
                                )
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))

                        Button {
                            dismiss()
                        } label: {
                            let fill = appState.effectiveAccentColor
                            Text("确定")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(fill.clioOnFilledColor(in: colorScheme))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(
                                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                                        .fill(fill)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                                        .strokeBorder(fill.clioFilledBorderColor(in: colorScheme), lineWidth: 0.8)
                                )
                        }
                        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))
                    }
                    .padding(.top, 4)
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 24)
            }
        }
        .clioSheetPresentation(detents: [.medium, .large])
    }
}
