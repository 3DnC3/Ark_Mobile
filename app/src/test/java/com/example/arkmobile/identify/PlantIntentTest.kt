package com.example.arkmobile.identify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlantIntentTest {

    @Test
    fun plantFoodAndMedicineQuestionsRouteToThePlantTool() {
        assertTrue(PlantIntent.isPlantQuestion("What plant is this?"))
        assertTrue(PlantIntent.isPlantQuestion("Are these berries edible?"))
        assertTrue(PlantIntent.isPlantQuestion("Which herb is good for a cough?"))
        assertTrue(PlantIntent.isPlantQuestion("Identify this flower"))
        assertTrue(PlantIntent.isPlantQuestion("Is this mushroom poisonous?"))
    }

    @Test
    fun unrelatedQuestionsDoNot() {
        assertFalse(PlantIntent.isPlantQuestion("How do I purify water?"))
        assertFalse(PlantIntent.isPlantQuestion("What is the capital of France?"))
        assertFalse(PlantIntent.isPlantQuestion("How do I change a tire?"))
    }
}
