// Copyright (c) 2026 YKN-hub
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

import Foundation

// @ninebot-theme
// id: amapnav
// swiftCase: amapNavigation
// kotlinCase: AMAP_NAV
// tier: community
// order: 1100
// name: 高德导航
// shortTag: 高德全屏导航
// subtitle: 高德地图全屏铺满 · 悬浮大车速 · 转向箭头优先
// description: 骑行导航全屏地图座舱：高德暗色底图与路线覆盖工作区，原生遮挡自动避让，转向指引清晰置顶，车速和功率读数无框悬浮，支持多尺寸屏幕。
// author: @YKN-hub
// authorUrl: https://github.com/YKN-hub
// appearance: dark
// brands: all
// screens: all
// tags: navigation, minimal
// entry: drawAmapNavigationTheme
// reactive: true
// navigation: true
// mapBackdrop: true
// continuousDynamic: false

// Chinese compass direction for a heading in degrees (north-clocked, 8 sectors).
private func amapNavigationChineseHeading(_ degrees: Double) -> String {
    let dirs = ["北", "东北", "东", "东南", "南", "西南", "西", "西北"]
    var d = degrees
    while (d < 0.0) { d += 360.0 }
    while (d >= 360.0) { d -= 360.0 }
    let idx = roundInt((d + 22.5) / 45.0) % 8
    return dirs[idx]
}

private func makeAmapNavigationPalette() -> DashThemePalette {
    return DashThemePalette(
        isDark: true,
        bgPrimary: rgba(0.0, 0.0, 0.0),
        surfaceFill: rgba(6.0, 12.0, 22.0, 0.85),
        surfaceStroke: rgba(0.0, 224.0, 255.0, 0.35),
        trackFill: rgba(22.0, 30.0, 44.0),
        textPrimary: rgba(248.0, 251.0, 255.0),
        textSecondary: rgba(196.0, 212.0, 230.0),
        textMuted: rgba(146.0, 166.0, 192.0),
        accentPrimary: rgba(0.0, 224.0, 255.0),
        accentSecondary: rgba(120.0, 246.0, 255.0),
        accentWarn: rgba(255.0, 186.0, 56.0),
        accentDanger: rgba(255.0, 44.0, 82.0),
        accentRegen: rgba(28.0, 236.0, 162.0)
    )
}

public func drawAmapNavigationTheme(canvas: DashCanvas, powerFX: PowerFXState, reactiveFX: ReactiveThemeState, s: TelemetrySnapshot) {
    let ctx = beginReactiveThemeFrame(themeKey: "amapnav", canvas: canvas, state: reactiveFX, powerFX: powerFX, s: s)
    let pal = makeAmapNavigationPalette()
    let sp = ctx.screen
    let m = ctx.metrics
    canvas.fillRect(rect: DashRect(x: 0.0, y: 0.0, width: sp.width, height: sp.height), color: pal.bgPrimary)
    canvas.save()
    canvas.clipOutKeepouts()

    if ctx.signals.isNavActive {
        let work = DashRect(
            x: sp.leftInset,
            y: sp.topInset,
            width: dMax(80.0, sp.width - sp.leftInset - sp.rightInset),
            height: dMax(64.0, sp.height - sp.topInset - sp.bottomInset)
        )
        let fullMap = SlotPlacement(rect: work, alpha: 1.0, scale: 1.0)
        drawNavViewportWidget(canvas: canvas, slot: fullMap, slideOffsetX: 0.0, ctx: ctx, pal: pal, frameStyle: NavFrameStyle.seamlessVignette)

        // Chinese compass overlay (top-center) so 朝向 reads as 北/东北/东… instead of the English "N".
        // Kept clear of the turn arrow (top-left) and speed (top-right).
        let navHeading = ctx.effectiveNav.mapHeadingDeg
        let navDir = amapNavigationChineseHeading(navHeading)
        let compassCX = work.midX
        let compassCY = work.minY + mHy(m, 34.0)
        canvas.drawRadialGlow(cx: compassCX, cy: compassCY, radius: mPx(m, 70.0), innerColor: rgba(0.0, 0.0, 0.0, 0.72), outerColor: rgba(0.0, 0.0, 0.0, 0.0))
        canvas.drawText(text: navDir, x: compassCX, y: compassCY, size: mSp(m, 26.0), weight: DashFontWeight.heavy, color: pal.textPrimary, align: DashTextAlign.center, monoDigits: false, glowColor: rgba(0.0, 224.0, 255.0, 0.42))
        canvas.drawText(text: "\(iMax(0, roundInt(navHeading)))°", x: compassCX, y: compassCY + mHy(m, 24.0), size: mSp(m, 13.0), weight: DashFontWeight.bold, color: pal.textSecondary, align: DashTextAlign.center, monoDigits: true)

        // Tire pressure overlay (top-left, under the turn arrow) — required by Spec v3.2 TPMS test
        // and surfaced during navigation for rider safety.
        if hasPriorityTirePressure(ctx) {
            drawTirePressureWidget(
                canvas: canvas,
                rect: DashRect(x: work.minX + mWx(m, 12.0), y: work.minY + mHy(m, 70.0), width: dMax(mWx(m, 150.0), work.width * 0.20), height: mHy(m, 22.0)),
                ctx: ctx, pal: pal, showFrame: false
            )
        }

        // Speed (top-right) — the primary readout during navigation.
        let speed = iMax(0, roundInt(ctx.s.speedKmh))
        let speedPt = dMin(mSp(m, speed >= 100 ? 72.0 : 88.0), work.width * 0.24)
        let speedX = work.maxX - mWx(m, 16.0)
        let speedY = work.minY + mHy(m, 62.0)
        canvas.drawRadialGlow(cx: speedX, cy: speedY, radius: mPx(m, 150.0), innerColor: rgba(0.0, 0.0, 0.0, 0.66), outerColor: rgba(0.0, 0.0, 0.0, 0.0))
        canvas.drawText(text: "\(speed)", x: speedX, y: speedY, size: speedPt, weight: DashFontWeight.heavy, color: pal.textPrimary, align: DashTextAlign.right, monoDigits: true, glowColor: rgba(0.0, 0.0, 0.0, 0.90))
        canvas.drawText(text: "km/h", x: speedX, y: speedY + mHy(m, 23.0), size: mSp(m, 14.0), weight: DashFontWeight.bold, color: pal.accentPrimary, align: DashTextAlign.right)

        // Remaining ETA + distance (left side, above the bottom edge).
        let navState = ctx.effectiveNav
        let remainDistText = navFormatRemainingDist(navState.remainingDistanceMeters)
        let etaText = navFormatRemainingTime(navState.remainingDurationSeconds)
        let etaX = work.minX + mWx(m, 14.0)
        let etaY = work.maxY - mHy(m, 58.0)
        canvas.drawRadialGlow(cx: etaX + mWx(m, 60.0), cy: etaY + mHy(m, 20.0), radius: mPx(m, 110.0), innerColor: rgba(0.0, 0.0, 0.0, 0.70), outerColor: rgba(0.0, 0.0, 0.0, 0.0))
        canvas.drawText(text: "剩余", x: etaX, y: etaY - mHy(m, 22.0), size: mSp(m, 12.5), weight: DashFontWeight.bold, color: pal.textMuted, align: DashTextAlign.left)
        canvas.drawText(text: remainDistText, x: etaX, y: etaY, size: mSp(m, 30.0), weight: DashFontWeight.heavy, color: pal.textPrimary, align: DashTextAlign.left, monoDigits: true, glowColor: rgba(0.0, 0.0, 0.0, 0.85))
        canvas.drawText(text: "预计 \(etaText)", x: etaX, y: etaY + mHy(m, 22.0), size: mSp(m, 15.0), weight: DashFontWeight.bold, color: pal.accentPrimary, align: DashTextAlign.left, monoDigits: true)

        // Power load-out + voltage (bottom-right) — kept fully inside the work rect so the
        // voltage line never spills past the bottom edge and collide with the watt value.
        let loadY = work.maxY - mHy(m, 90.0)
        drawSharedLoadReadoutWidget(canvas: canvas, slot: SlotPlacement(rect: DashRect(x: work.maxX - mWx(m, 200.0), y: loadY, width: mWx(m, 180.0), height: mHy(m, 64.0)), alpha: 1.0, scale: 1.0), ctx: ctx, pal: pal, skew: 0.0, showSubtitle: false)
        if let vt = ctx.battery.voltageText {
            canvas.drawText(text: vt, x: work.maxX - mWx(m, 16.0), y: loadY + mHy(m, 74.0), size: mSp(m, 14.0), weight: DashFontWeight.bold, color: pal.textSecondary, align: DashTextAlign.right, monoDigits: true)
        }
    } else {
        let stage = resolveResponsiveStage(ctx: ctx, policy: UpperLayoutPolicy.expandHeroWhenNoNav)
        let hero = stage.upperHeroSlot.rect
        let speed = iMax(0, roundInt(ctx.s.speedKmh))

        // Speed wake aura
        canvas.drawRadialGlow(
            cx: hero.midX, cy: hero.midY,
            radius: dMin(hero.width * 0.55, hero.height * 0.90),
            innerColor: withAlpha(pal.accentPrimary, 0.16 + ctx.fx.speedFrac * 0.18),
            outerColor: rgba(0.0, 0.0, 0.0, 0.0)
        )

        // Cruise speed ring: full track plus a live arc that fills with speed.
        let ringR = dMin(hero.width * 0.46, hero.height * 0.62)
        let liveSweep = 270.0 * dMax(ctx.fx.speedFrac, 0.04)
        canvas.drawArc(cx: hero.midX, cy: hero.midY, radius: ringR, startDeg: 135.0, endDeg: 405.0, color: withAlpha(pal.trackFill, 0.85), lineWidth: mLine(m, 6.0), cap: DashLineCap.round)
        canvas.drawArc(cx: hero.midX, cy: hero.midY, radius: ringR, startDeg: 135.0, endDeg: 135.0 + liveSweep, color: withAlpha(pal.accentPrimary, 0.92), lineWidth: mLine(m, 6.0), cap: DashLineCap.round)

        // Faint map grid behind the hero so the cruise view reads as a map cockpit.
        let dividerY = hero.maxY - mHy(m, 6.0)
        let gridTop = hero.minY + hero.height * 0.34
        canvas.drawLine(x1: hero.minX + mWx(m, 8.0), y1: gridTop, x2: hero.maxX - mWx(m, 8.0), y2: gridTop, color: withAlpha(pal.surfaceStroke, 0.35), width: mLine(m, 1.0), cap: DashLineCap.butt)
        canvas.drawLine(x1: hero.midX, y1: hero.minY + mHy(m, 12.0), x2: hero.midX, y2: dividerY - mHy(m, 8.0), color: withAlpha(pal.surfaceStroke, 0.28), width: mLine(m, 1.0), cap: DashLineCap.butt)

        // Gauge tick marks around the cruise speed ring (12 cardinal ticks).
        for tick in 0..<12 {
            let angle = (toDouble(tick) * 30.0 - 90.0) * 0.017453292519943295
            let inner = ringR + mPx(m, 8.0)
            let outer = ringR + mPx(m, tick % 3 == 0 ? 16.0 : 12.0)
            canvas.drawLine(
                x1: hero.midX + dCos(angle) * inner,
                y1: hero.midY + dSin(angle) * inner,
                x2: hero.midX + dCos(angle) * outer,
                y2: hero.midY + dSin(angle) * outer,
                color: withAlpha(pal.textMuted, tick % 3 == 0 ? 0.85 : 0.5),
                width: mLine(m, tick % 3 == 0 ? 2.0 : 1.2),
                cap: DashLineCap.round
            )
        }

        // Heading readout (top-left of hero)
        let deg = iMax(0, roundInt(ctx.s.headingDegrees)) % 360
        canvas.drawText(text: ctx.s.compassLabel, x: hero.minX + mWx(m, 10.0), y: hero.minY + mHy(m, 14.0), size: mSp(m, 15.0), weight: DashFontWeight.bold, color: pal.textSecondary, align: DashTextAlign.left)
        canvas.drawText(text: "\(deg)°", x: hero.minX + mWx(m, 10.0), y: hero.minY + mHy(m, 38.0), size: mSp(m, 19.0), weight: DashFontWeight.heavy, color: pal.textPrimary, align: DashTextAlign.left, monoDigits: true)

        // Clock (top-right of hero)
        canvas.drawText(text: snapshotClockText(ctx.s), x: hero.maxX - mWx(m, 10.0), y: hero.minY + mHy(m, 16.0), size: mSp(m, 18.0), weight: DashFontWeight.heavy, color: pal.textSecondary, align: DashTextAlign.right, monoDigits: true)

        // Hero speed
        let speedPt = dMin(mSp(m, speed >= 100 ? 116.0 : 146.0), hero.width * 0.40)
        canvas.drawText(text: "\(speed)", x: hero.midX, y: hero.midY, size: speedPt, weight: DashFontWeight.heavy, color: pal.textPrimary, align: DashTextAlign.center, monoDigits: true, glowColor: pal.accentPrimary)
        canvas.drawText(text: "km/h", x: hero.midX, y: hero.maxY - mHy(m, 14.0), size: mSp(m, 15.0), weight: DashFontWeight.bold, color: pal.accentPrimary, align: DashTextAlign.center)

        // Load readout (power / G)
        drawSharedLoadReadoutWidget(canvas: canvas, slot: stage.midLoadSlot, ctx: ctx, pal: pal, skew: 0.0, showSubtitle: true)

        // Left lower: trip & max speed
        let trip = formatSingleMetric(kind: MetricKind.tripDistance, ctx: ctx, pal: pal)
        let maxS = formatSingleMetric(kind: MetricKind.maxSpeed, ctx: ctx, pal: pal)
        let leftR = stage.lowerLeftSlot.rect
        let labelY = leftR.minY + leftR.height * 0.10
        let valueY = leftR.minY + leftR.height * 0.45
        let unitY = leftR.minY + leftR.height * 0.72
        canvas.drawText(text: trip.label, x: leftR.minX, y: labelY, size: mSp(m, 12.5), weight: DashFontWeight.bold, color: pal.textMuted, align: DashTextAlign.left)
        canvas.drawText(text: trip.value, x: leftR.minX, y: valueY, size: mSp(m, 24.0), weight: DashFontWeight.heavy, color: pal.textPrimary, align: DashTextAlign.left, monoDigits: true)
        canvas.drawText(text: trip.unit, x: leftR.minX, y: unitY, size: mSp(m, 12.0), weight: DashFontWeight.bold, color: pal.textMuted, align: DashTextAlign.left)

        let col2X = leftR.minX + leftR.width * 0.50
        canvas.drawText(text: maxS.label, x: col2X, y: labelY, size: mSp(m, 12.5), weight: DashFontWeight.bold, color: pal.textMuted, align: DashTextAlign.left)
        canvas.drawText(text: maxS.value, x: col2X, y: valueY, size: mSp(m, 24.0), weight: DashFontWeight.heavy, color: pal.accentWarn, align: DashTextAlign.left, monoDigits: true)
        canvas.drawText(text: maxS.unit, x: col2X, y: unitY, size: mSp(m, 12.0), weight: DashFontWeight.bold, color: pal.accentWarn, align: DashTextAlign.left)

        // Tire pressure (widget handles its own 0.02 alpha visibility threshold internally)
        drawTirePressureWidget(
            canvas: canvas,
            rect: DashRect(x: leftR.minX, y: leftR.maxY - mHy(m, 22.0), width: dMax(leftR.width * 0.94, mWx(m, 200.0)), height: mHy(m, 22.0)),
            ctx: ctx, pal: pal, showFrame: false
        )

        // Right lower: range (with GPS avg-speed fallback) + voltage, NOT phone-battery fallback
        let rngSlot = formatSingleMetric(kind: MetricKind.vehicleRange, ctx: ctx, pal: pal)
        let rightR = stage.lowerRightSlot.rect
        let bLabelX = rightR.maxX - rightR.width * 0.42
        let bDisplay = rngSlot.unit.isEmpty ? rngSlot.value : "\(rngSlot.value)\(rngSlot.unit)"
        canvas.drawText(text: rngSlot.label, x: bLabelX, y: labelY, size: mSp(m, 12.5), weight: DashFontWeight.bold, color: pal.textMuted, align: DashTextAlign.left)
        canvas.drawText(text: bDisplay, x: bLabelX, y: valueY, size: mSp(m, 24.0), weight: DashFontWeight.heavy, color: rngSlot.color, align: DashTextAlign.left, monoDigits: true)
        canvas.drawText(text: rngSlot.unit, x: bLabelX, y: unitY, size: mSp(m, 12.0), weight: DashFontWeight.bold, color: pal.textMuted, align: DashTextAlign.left)

        // Battery % + voltage (right-aligned)
        let rAnchorX = rightR.maxX
        canvas.drawText(text: ctx.battery.percentText, x: rAnchorX, y: labelY, size: mSp(m, 12.5), weight: DashFontWeight.bold, color: pal.textMuted, align: DashTextAlign.right)
        if let vt = ctx.battery.voltageText {
            canvas.drawText(text: vt, x: rAnchorX, y: valueY, size: mSp(m, 22.0), weight: DashFontWeight.heavy, color: pal.textSecondary, align: DashTextAlign.right, monoDigits: true)
        }

        // Speed history trace
        let plot = DashRect(x: bLabelX, y: unitY + mHy(m, 2.0), width: rightR.maxX - bLabelX, height: mHy(m, 16.0))
        let frame = DashPath()
        frame.addRect(plot)
        canvas.strokePath(path: frame, color: withAlpha(pal.textMuted, 0.45), lineWidth: mLine(m, 1.0), cap: DashLineCap.round, join: DashLineJoin.round, dash: nil)
        let hist = ctx.s.speedHistory
        if hist.count >= 2 {
            let n = hist.count
            let maxV = dMax(1.0, ctx.s.maxSpeedKmh)
            let path = DashPath()
            for i in 0..<n {
                let px = plot.x + plot.width * (toDouble(i) / toDouble(n - 1))
                let v = dClamp(hist[i] / maxV, 0.0, 1.0)
                let py = plot.maxY - plot.height * v
                if (i == 0) { path.moveTo(px, py) } else { path.lineTo(px, py) }
            }
            canvas.strokePath(path: path, color: pal.accentPrimary, lineWidth: mLine(m, 2.0), cap: DashLineCap.round, join: DashLineJoin.round, dash: nil)
        }

        // Source indicator dot
        let src = sourceIndicator(s: ctx.s, darkStyle: true)
        canvas.fillCircle(cx: leftR.minX + mPx(m, 4.0), cy: leftR.maxY - mHy(m, 4.0), radius: mPx(m, 3.5), color: src.color)
    }
    canvas.restore()
}
