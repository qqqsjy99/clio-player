import SwiftUI

private enum DonateChannel: String {
    case wechat
    case alipay
}

struct DonateView: View {
    @State private var channel: DonateChannel = .wechat
    @State private var toastMessage: String?

    var body: some View {
        VStack(spacing: 14) {
            // 微信 / 支付宝胶囊切换
            HStack(spacing: 4) {
                channelButton(.wechat, title: "微信")
                channelButton(.alipay, title: "支付宝")
            }
            .padding(4)
            .frame(maxWidth: 240)
            .background(Color.secondary.opacity(0.14), in: Capsule())
            .padding(.top, 8)

            // 可左右滑动切换且随手指 3D 旋转的立体收款码卡片
            GeometryReader { geo in
                let maxW = min(geo.size.width, 286)
                let maxH = geo.size.height
                let ratio: CGFloat = 0.68
                let cardW = (maxW / maxH > ratio) ? maxH * ratio : maxW
                let cardH = cardW / ratio

                Donate3DCard(channel: channel) {
                    withAnimation(.spring(response: 0.45, dampingFraction: 0.78)) {
                        channel = (channel == .wechat) ? .alipay : .wechat
                    }
                }
                .frame(width: cardW, height: cardH)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }

            // 保存并打开扫一扫
            Button {
                saveQRToPhotos(channel) { ok in
                    if ok {
                        openScanner(channel)
                    } else {
                        toastMessage = "保存收款码失败，请检查相册权限"
                    }
                }
            } label: {
                Text(channel == .wechat ? "保存并打开微信扫一扫" : "保存并打开支付宝扫一扫")
                    .font(.headline)
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 48)
                    .background(
                        channel == .wechat
                            ? Color(red: 0.03, green: 0.76, blue: 0.38)
                            : Color(red: 0.09, green: 0.47, blue: 1.0),
                        in: Capsule()
                    )
            }
            .buttonStyle(.plain)

            // 保存收款码
            Button {
                saveQRToPhotos(channel) { ok in
                    toastMessage = ok ? "收款码已保存至相册" : "保存收款码失败，请检查相册权限"
                }
            } label: {
                Text("保存收款码")
                    .font(.body.weight(.medium))
                    .foregroundStyle(.primary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 48)
                    .background(Color.secondary.opacity(0.14), in: Capsule())
            }
            .buttonStyle(.plain)
            .padding(.bottom, 12)
        }
        .padding(.horizontal, 20)
        .navigationTitle("赞赏")
        .navigationBarTitleDisplayMode(.inline)
        .alert("提示", isPresented: Binding(
            get: { toastMessage != nil },
            set: { if !$0 { toastMessage = nil } }
        )) {
            Button("确定", role: .cancel) { toastMessage = nil }
        } message: {
            Text(toastMessage ?? "")
        }
    }

    private func channelButton(_ target: DonateChannel, title: String) -> some View {
        Button {
            withAnimation(.spring(response: 0.4, dampingFraction: 0.8)) {
                channel = target
            }
        } label: {
            Text(title)
                .font(.subheadline.weight(channel == target ? .semibold : .medium))
                .foregroundStyle(channel == target ? .primary : .secondary)
                .frame(maxWidth: .infinity)
                .frame(height: 36)
                .background(
                    channel == target ? Color(.systemBackground) : Color.clear,
                    in: Capsule()
                )
        }
        .buttonStyle(.plain)
    }

    private func saveQRToPhotos(_ target: DonateChannel, completion: @escaping (Bool) -> Void) {
        let name = target == .wechat ? "qr_donate_wechat" : "qr_donate_alipay"
        guard let image = UIImage(named: name) else {
            completion(false)
            return
        }
        UIImageWriteToSavedPhotosAlbum(image, nil, nil, nil)
        completion(true)
    }

    private func openScanner(_ target: DonateChannel) {
        let scheme = target == .wechat ? "weixin://scanqrcode" : "alipays://platformapi/startapp?saId=10000007"
        if let url = URL(string: scheme), UIApplication.shared.canOpenURL(url) {
            UIApplication.shared.open(url)
        } else {
            toastMessage = "收款码已保存至相册，请打开对应应用扫一扫"
        }
    }
}

private struct Donate3DCard: View {
    let channel: DonateChannel
    let onSwipeSwitch: () -> Void

    @State private var rotY: Double = 0
    @State private var rotX: Double = 0
    @State private var flipStep: Int = 0
    @State private var swipeDirection: Int = 1

    var body: some View {
        let switchDeg = Double(flipStep) * 180.0
        let norm = ((switchDeg.truncatingRemainder(dividingBy: 360.0)) + 360.0).truncatingRemainder(dividingBy: 360.0)
        let contentFix = (norm >= 90 && norm <= 270) ? 180.0 : 0.0

        ZStack {
            LinearGradient(
                colors: channel == .wechat
                    ? [Color(red: 0.08, green: 0.78, blue: 0.40), Color(red: 0.03, green: 0.62, blue: 0.31), Color(red: 0.02, green: 0.49, blue: 0.23)]
                    : [Color(red: 0.16, green: 0.53, blue: 1.0), Color(red: 0.07, green: 0.41, blue: 0.92), Color(red: 0.04, green: 0.29, blue: 0.72)],
                startPoint: .top,
                endPoint: .bottom
            )

            // 金属拉丝纹路
            Canvas { ctx, size in
                let count = 48
                for i in 0..<count {
                    let x = size.width * CGFloat(i) / CGFloat(count)
                    var path = Path()
                    path.move(to: CGPoint(x: x, y: 0))
                    path.addLine(to: CGPoint(x: x + size.width * 0.06, y: size.height))
                    ctx.stroke(path, with: .color(.white.opacity(i % 3 == 0 ? 0.05 : 0.02)), lineWidth: 1)
                }
            }

            VStack(spacing: 0) {
                Text(channel == .wechat ? "微信赞赏" : "支付宝赞赏")
                    .font(.headline.bold())
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, alignment: .leading)

                Spacer()

                Image(channel == .wechat ? "qr_donate_wechat" : "qr_donate_alipay")
                    .resizable()
                    .scaledToFit()
                    .padding(12)
                    .background(Color.white, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .aspectRatio(1, contentMode: .fit)
                    .padding(.horizontal, 12)

                Spacer()

                Text("十减一")
                    .font(.headline.bold())
                    .foregroundStyle(.white)
                Text(channel == .wechat ? "微信扫一扫，请作者喝杯咖啡" : "支付宝扫一扫，请作者喝杯咖啡")
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.88))
                    .padding(.top, 3)
            }
            .padding(22)
            .rotation3DEffect(.degrees(contentFix), axis: (x: 0, y: 1, z: 0))
        }
        .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
        .shadow(
            color: (channel == .wechat ? Color.green : Color.blue).opacity(0.38),
            radius: 16,
            y: 8
        )
        .rotation3DEffect(.degrees(rotY + switchDeg), axis: (x: 0, y: 1, z: 0), perspective: 0.5)
        .rotation3DEffect(.degrees(rotX), axis: (x: 1, y: 0, z: 0), perspective: 0.5)
        .onChange(of: channel) { _ in
            flipStep += swipeDirection
        }
        .gesture(
            DragGesture()
                .onChanged { value in
                    rotY = max(-55, min(55, Double(value.translation.width) * 0.25))
                    rotX = max(-18, min(18, -Double(value.translation.height) * 0.14))
                }
                .onEnded { value in
                    if abs(value.translation.width) >= 64 {
                        swipeDirection = value.translation.width >= 0 ? 1 : -1
                        onSwipeSwitch()
                    }
                    withAnimation(.spring(response: 0.4, dampingFraction: 0.72)) {
                        rotY = 0
                        rotX = 0
                    }
                }
        )
    }
}
