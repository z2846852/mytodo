package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryMealCandidatesTest {
    @Test fun broadFoodLabelsRankWithoutPromotingScreenshotsOrTableware() {
        assertTrue(GalleryMealCandidates.score(listOf("Cuisine" to 0.8f),false)>=GalleryMealCandidates.THRESHOLD)
        assertEquals(0f,GalleryMealCandidates.score(listOf("Food" to 0.99f),true),0f)
        assertEquals(0f,GalleryMealCandidates.score(listOf("Tableware" to 0.99f,"Receipt" to 0.8f),false),0f)
    }
}
