package local.youyu.xiaozhang.store

enum class ExpenseIcon(val title: String, private vararg val aliases: String) {
    Dining("餐饮", "美食", "外卖"),
    Transit("交通", "出行", "打车", "地铁"),
    Shopping("购物", "网购"),
    Other("其他"),
    Drinks("饮品", "咖啡", "奶茶"),
    Housing("住房", "住宿", "房租", "家居", "居家"),
    Entertainment("娱乐", "游戏", "影音"),
    Medical("医疗", "健康", "药品"),
    Learning("学习", "教育", "书籍"),
    Telecom("通讯", "数码", "电子"),
    Gifts("人情礼物", "人情", "礼物", "社交"),
    Travel("旅行", "门票", "旅游"),
    Pets("宠物"),
    RedPacket("红包"),
    Groceries("生鲜"),
    Household("日用"),
    Sports("运动"),
    Clothing("服饰"),
    Utilities("水电"),
    Subscription("订阅");

    companion object {
        fun forName(name: String): ExpenseIcon {
            val label = name.trim()
            return entries.firstOrNull { it.title == label || label in it.aliases } ?: Other
        }
    }
}
