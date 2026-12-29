package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class NavigationTest {
    @Test fun tabsAreDistinctAndBackAlwaysReachesPlayback(){
        assertEquals(listOf(AppPage.PLAY,AppPage.OVERLAY,AppPage.ROLES,AppPage.SETTINGS),AppPage.tabs)
        for(page in AppPage.entries){
            val path=generateSequence(page){it.back}.take(AppPage.entries.size+1).toList()
            assertEquals(AppPage.PLAY,path.last())
            assertEquals(path.size,path.distinct().size)
        }
    }
    @Test fun subPagesReturnToTheirOwnSection(){
        assertEquals(AppPage.PLAY,AppPage.NETWORK.back)
        for(section in listOf(AppPage.BUFFER,AppPage.CAPTURE,AppPage.DEBUG,AppPage.ABOUT)){
            assertEquals(AppPage.SETTINGS,section.back)
        }
        assertEquals(AppPage.ABOUT,AppPage.LICENSES.back)
    }
}
