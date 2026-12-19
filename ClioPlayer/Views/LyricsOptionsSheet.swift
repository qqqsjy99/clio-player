import SwiftUI

/// 轻量、即时响应的歌词设置面板。
/// 用自定义 Sheet 取代多层系统 Menu，避免嵌套菜单在 iOS 26 上展开慢、点击无响应，
/// 同时把每个主题的渐变、字体与 PV 特效直接做成可预览卡片。
struct LyricsOptionsSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    let song: Song
    let onShare: () -> Void

    @State private var isTranslating = false
    @State private var offsetDraft: Int64?

    private var lyricOffsetMs: Int64 {
        offsetDraft ?? appState.lyricTiming.offset(for: song.id)
    }

    private var settings: AuraSettings { appState.settings }

    /// 歌词设置面板固定深色磨砂，前景强调色按深色背景自适应对比度。
    private var readableAccent: Color { appState.readableAccentColor(for: .dark) }

    private let fontSizes: [(Double, String)] = [
        (16, "极小"), (19, "小"), (22, "常规"), (26, "大"), (30, "极大")
    ]

    var body: some View {
        ClioSheetContainer(title: "歌词设置", subtitle: "逐字歌词 · 主题 · 显示效果") {
            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 20) {
                    themeSection
                    displaySection
                    timingSection
                    actionSection
                }
                .padding(.horizontal, 20)
                .padding(.top, 6)
                .padding(.bottom, 28)
            }
        }
        .clioSheetPresentation(detents: [.medium, .large], preferDark: true)
        .onChange(of: song.id) { _ in offsetDraft = nil }
    }

    // MARK: - 主题

    private var themeSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text("歌词主题")
                    .font(.system(size: 15, weight: .bold))
                Spacer()
                Text(settings.lyricTheme.rawValue)
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(.secondary)
            }

            LazyVGrid(columns: [GridItem(.adaptive(minimum: 96, maximum: 150), spacing: 10)],
                      spacing: 10) {
                ForEach(LyricThemeStyle.allCases) { theme in
                    themeCard(theme)
                }
            }
        }
    }

    private func themeCard(_ theme: LyricThemeStyle) -> some View {
        let spec = LyricThemeSpec.spec(for: theme)
        let selected = settings.lyricTheme == theme
        let previewBase = Font.system(size: 13, weight: spec.mainWeight, design: spec.fontDesign)
        let previewFont = spec.italicMain ? previewBase.italic() : previewBase
        return Button {
            appState.updateSettings { $0.lyricTheme = theme }
            ClioHaptics.selection()
        } label: {
            ZStack(alignment: .bottomLeading) {
                ClioLyricThemeBackdrop(theme: theme, isPlaying: false)

                LinearGradient(colors: [.clear, .black.opacity(0.56)],
                               startPoint: .center, endPoint: .bottom)

                VStack(alignment: .leading, spacing: 2) {
                    (Text("逐字").foregroundColor(spec.accent)
                        + Text("歌词").foregroundColor(spec.ink.opacity(0.68)))
                        .font(previewFont)
                        .lineLimit(1)
                    Text(theme.rawValue)
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.92))
                        .lineLimit(1)
                }
                .padding(.horizontal, 9)
                .padding(.bottom, 8)

                if selected {
                    Image(systemName: "checkmark.circle.fill")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(.white, spec.accent)
                        .padding(7)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                }
            }
            .frame(height: 86)
            .clipShape(RoundedRectangle(cornerRadius: 13, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 13, style: .continuous)
                    .strokeBorder(selected ? spec.accent.opacity(0.95) : Color.white.opacity(0.13),
                                  lineWidth: selected ? 2 : 0.7)
            )
            .shadow(color: selected ? spec.glow.opacity(0.28) : .clear, radius: 8)
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.96))
        .accessibilityLabel("歌词主题 \(theme.rawValue)")
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    // MARK: - 显示

    private var displaySection: some View {
        VStack(spacing: 0) {
            settingToggle(
                title: "显示歌词翻译",
                subtitle: "有翻译时在逐字歌词下方显示",
                icon: "character.book.closed",
                isOn: Binding(
                    get: { settings.showLyricTranslation },
                    set: { value in appState.updateSettings { $0.showLyricTranslation = value } }
                )
            )
            Divider().opacity(0.18).padding(.leading, 42)
            settingToggle(
                title: "沉浸柔焦",
                subtitle: "非当前行轻微模糊，突出正在演唱的一句",
                icon: "sparkles",
                isOn: Binding(
                    get: { settings.immersiveLyrics },
                    set: { value in appState.updateSettings { $0.immersiveLyrics = value } }
                )
            )
            Divider().opacity(0.18).padding(.leading, 42)

            VStack(alignment: .leading, spacing: 9) {
                HStack {
                    Label("歌词字号", systemImage: "textformat.size")
                        .font(.system(size: 14, weight: .semibold))
                    Spacer()
                    Text(fontSizes.first(where: { abs($0.0 - settings.lyricFontSize) < 1 })?.1 ?? "自定义")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(.secondary)
                }
                HStack(spacing: 7) {
                    ForEach(fontSizes, id: \.0) { size, label in
                        let selected = abs(settings.lyricFontSize - size) < 1
                        let fill = appState.effectiveAccentColor
                        let onFill = fill.clioOnFilledColor(in: .dark)
                        Button {
                            appState.updateSettings { $0.lyricFontSize = size }
                            ClioHaptics.selection()
                        } label: {
                            Text(label)
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(selected ? onFill : Color.primary.opacity(0.82))
                                .frame(maxWidth: .infinity)
                                .frame(height: 32)
                                .background(
                                    Capsule().fill(selected
                                        ? fill
                                        : Color.white.opacity(0.08))
                                )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.vertical, 12)
        }
        .padding(.horizontal, 14)
        .background(Color.white.opacity(0.055), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func settingToggle(
        title: String,
        subtitle: String,
        icon: String,
        isOn: Binding<Bool>
    ) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 15, weight: .medium))
                .foregroundStyle(readableAccent)
                .frame(width: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.system(size: 14, weight: .semibold))
                Text(subtitle).font(.system(size: 11)).foregroundStyle(.secondary)
            }
            Spacer(minLength: 8)
            Toggle("", isOn: isOn)
                .labelsHidden()
                .tint(readableAccent)
        }
        .padding(.vertical, 11)
    }

    // MARK: - 时间轴

    private var timingSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("歌词偏移", systemImage: "timer")
                    .font(.system(size: 14, weight: .semibold))
                Spacer()
                Text(LyricTimingPreferences.display(lyricOffsetMs))
                    .font(.system(size: 12, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.secondary)
            }
            Slider(value: Binding(
                get: { Double(lyricOffsetMs) },
                set: { offsetDraft = Int64($0) }
            ), in: Double(LyricTimingPreferences.range.lowerBound)...Double(LyricTimingPreferences.range.upperBound),
               step: Double(LyricTimingPreferences.step), onEditingChanged: { editing in
                if !editing, let offsetDraft { setOffset(offsetDraft) }
            }) {
                Text("歌曲歌词偏移")
            }
            .tint(readableAccent)
            .accessibilityValue(LyricTimingPreferences.display(lyricOffsetMs))

            if appState.currentSong?.id == song.id, !appState.lyrics.isEmpty {
                TimelineView(.periodic(from: .now, by: 0.2)) { _ in
                    let time = max(0, appState.audio.livePlaybackTimeMs() + lyricOffsetMs)
                    let line = appState.lyrics.last { $0.timeMs <= time } ?? appState.lyrics.first
                    Text(line?.text ?? "")
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(2)
                        .frame(minHeight: 36, alignment: .leading)
                }
            }

            HStack(spacing: 8) {
                offsetButton(title: "延后 0.1s", icon: "minus") {
                    setOffset(lyricOffsetMs - LyricTimingPreferences.step)
                }
                offsetButton(title: "提前 0.1s", icon: "plus") {
                    setOffset(lyricOffsetMs + LyricTimingPreferences.step)
                }
            }
            HStack(spacing: 8) {
                offsetButton(title: "跟随全局", icon: "globe") { setOffset(nil) }
                    .disabled(appState.lyricTiming.override(for: song.id) == nil)
                offsetButton(title: "重置", icon: "arrow.counterclockwise") { setOffset(0) }
            }
            Text(appState.lyricTiming.override(for: song.id) == nil
                 ? "跟随全局 · \(LyricTimingPreferences.display(appState.lyricTiming.globalOffsetMs))"
                 : "仅对这首歌曲生效")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(14)
        .background(Color.white.opacity(0.055), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func setOffset(_ offset: Int64?) {
        appState.updateLyricTiming { $0.setOffset(offset, for: song.id) }
        offsetDraft = nil
    }

    private func offsetButton(title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: icon).font(.system(size: 12, weight: .semibold))
                Text(title).font(.system(size: 11.5, weight: .semibold))
            }
            .foregroundStyle(.primary.opacity(0.88))
            .frame(maxWidth: .infinity)
            .frame(minHeight: 44)
            .background(Color.white.opacity(0.075), in: Capsule())
        }
        .buttonStyle(ClioPressScaleButtonStyle(scale: 0.95))
    }

    // MARK: - 操作

    private var actionSection: some View {
        VStack(spacing: 9) {
            Button {
                isTranslating = true
                Task {
                    await appState.translateCurrentLyricsWithLlm()
                    isTranslating = false
                }
            } label: {
                actionRow(
                    title: isTranslating ? "大模型翻译中…" : "用大模型翻译当前歌词",
                    subtitle: "使用设置中配置的大模型接口",
                    icon: "wand.and.stars",
                    busy: isTranslating
                )
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.97))
            .disabled(isTranslating)

            Button {
                dismiss()
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.22) {
                    onShare()
                }
            } label: {
                actionRow(
                    title: "生成歌词分享卡片",
                    subtitle: "把当前歌词与封面导出为图片",
                    icon: "square.and.arrow.up",
                    busy: false
                )
            }
            .buttonStyle(ClioPressScaleButtonStyle(scale: 0.97))
        }
    }

    private func actionRow(title: String, subtitle: String, icon: String, busy: Bool) -> some View {
        HStack(spacing: 11) {
            ZStack {
                Circle().fill(readableAccent.opacity(0.16))
                if busy {
                    ProgressView().scaleEffect(0.72)
                } else {
                    Image(systemName: icon)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(readableAccent)
                }
            }
            .frame(width: 34, height: 34)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.system(size: 14, weight: .semibold)).foregroundStyle(.primary)
                Text(subtitle).font(.system(size: 11)).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(.tertiary)
        }
        .padding(12)
        .background(Color.white.opacity(0.055), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
    }
}
