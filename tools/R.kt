package com.gaokao.score.app

/**
 * 本机类型检查用的 R 桩。
 *
 * 真机上 R 由 aapt2 从 res/ 生成；本机没有 aapt2 的 aarch64 版本，
 * 所以这里手工列出代码里引用到的资源 id，让 kotlinc 能过类型检查。
 * **新增 R.xxx 引用时记得同步这里**，否则 tools/check.py 会报 unresolved reference。
 */
public object R {
    public object id {
        public const val widget_root: Int = 1
        public const val widget_title: Int = 2
        public const val widget_refresh: Int = 3
        public const val widget_chart: Int = 4
        public const val widget_gap: Int = 5
        public const val widget_countdown: Int = 6
    }

    public object layout {
        public const val widget_score: Int = 10
    }

    public object xml {
        public const val score_widget_info: Int = 11
    }

    public object drawable {
        public const val widget_bg: Int = 12
        public const val widget_button_bg: Int = 13
        public const val ic_launcher_foreground: Int = 14
    }

    public object string {
        public const val app_name: Int = 20
        public const val widget_label: Int = 21
        public const val widget_description: Int = 22
    }

    public object mipmap {
        public const val ic_launcher: Int = 30
        public const val ic_launcher_round: Int = 31
    }

    public object color {
        public const val ic_launcher_background: Int = 40
    }
}
