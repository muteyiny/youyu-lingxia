package local.youyu.xiaozhang

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import local.youyu.xiaozhang.demo.DemoBook
import local.youyu.xiaozhang.ui.*
import java.time.LocalDate

private val book = DemoBook(LocalDate.of(2026,11,18))

@Preview @Composable fun HomePreview() {
    YouyuApp(book,Appearance.System,{},Destination.Home)
}

@Preview @Composable fun BillsPreview() {
    YouyuApp(book,Appearance.System,{},Destination.Bills)
}

@Preview @Composable fun StatsPreview() {
    YouyuApp(book,Appearance.System,{},Destination.Stats)
}

@Preview @Composable fun PlansPreview() {
    YouyuApp(book,Appearance.System,{},Destination.Plans)
}

@Preview @Composable fun ProfilePreview() {
    YouyuApp(book,Appearance.System,{},Destination.Profile)
}

@Preview @Composable fun AccountsPreview() {
    PaperTheme(isSystemInDarkTheme()) { Surface(color=colors.background) { Page { AssetStack(book,true,{},{}) } } }
}
@Preview @Composable fun RepayPreview() {
    PaperTheme(isSystemInDarkTheme()) { Surface(color=colors.surface) { Page { DraftForm(book,true,"日常账本") {} } } }
}
@Preview @Composable fun FontProbePreview() = FontProbe()
@Preview @Composable fun GalleryPreview() = ComponentGallery()
