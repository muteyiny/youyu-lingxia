package local.youyu.xiaozhang.ui

import local.youyu.xiaozhang.R

enum class Destination(val title: String, val icon: Int) {
    Home("首页", R.drawable.ic_fn_home),
    Bills("账单", R.drawable.ic_fn_bills),
    Stats("统计", R.drawable.ic_fn_stats),
    Plans("计划", R.drawable.ic_fn_plans),
    Profile("我的", R.drawable.ic_fn_profile),
}

enum class Appearance(val title: String) { System("跟随系统"), Light("浅色"), Dark("深色") }
