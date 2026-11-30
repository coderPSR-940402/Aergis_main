package com.airgesture.control

internal object GuidedControlsPreset {
    enum class Task(val actions: List<AirAction>) {
        POINTER(listOf(AirAction.TAP, AirAction.BACK, AirAction.PAUSE_CONTROL)),
        BROWSE(listOf(AirAction.NEXT_ITEM, AirAction.SELECT_ITEM, AirAction.PREVIOUS_ITEM, AirAction.BACK)),
        MEDIA(listOf(AirAction.MEDIA_PLAY_PAUSE, AirAction.MEDIA_NEXT, AirAction.MEDIA_PREVIOUS, AirAction.PAUSE_CONTROL))
    }

    data class Choice(val action: AirAction, val existing: RegisteredGesture?, val available: List<RegisteredGesture>)

    private val generalPoses = listOf(RegisteredGesture.THUMB_DOWN, RegisteredGesture.OK, RegisteredGesture.THREE_FINGERS,
        RegisteredGesture.FOUR_FINGERS, RegisteredGesture.L_SHAPE, RegisteredGesture.HORNS,
        RegisteredGesture.SHAKA, RegisteredGesture.I_LOVE_YOU)

    private val preferredPoses = mapOf(
        AirAction.NEXT_ITEM to RegisteredGesture.THREE_FINGERS,
        AirAction.SELECT_ITEM to RegisteredGesture.OK,
        AirAction.PREVIOUS_ITEM to RegisteredGesture.FOUR_FINGERS,
        AirAction.PAUSE_CONTROL to RegisteredGesture.THUMB_DOWN,
        AirAction.MEDIA_PLAY_PAUSE to RegisteredGesture.L_SHAPE,
        AirAction.MEDIA_NEXT to RegisteredGesture.HORNS,
        AirAction.MEDIA_PREVIOUS to RegisteredGesture.SHAKA
    )

    fun preview(task: Task, current: Map<RegisteredGesture, AirAction>, pointerEnabled: Boolean): List<Choice> =
        task.actions.map { action ->
            val pointerActive = task == Task.POINTER || pointerEnabled
            val existing = current.entries.firstOrNull { (pose, assigned) ->
                action == assigned && GestureActionPolicy.isClassifierActionEnabled(true, assigned, pointerActive, pose)
            }?.key
            val poses = listOfNotNull(preferredPoses[action]) + generalPoses + RegisteredGesture.entries.filterNot { it.isDirectionalGun }
            val options = poses.distinct().filter {
                (current[it] ?: AirAction.NONE) == AirAction.NONE &&
                    GestureActionPolicy.isClassifierActionEnabled(true, action, pointerActive, it)
            }
            Choice(action, existing, options)
        }

    fun suggest(choices: List<Choice>, preferred: Map<AirAction, RegisteredGesture> = emptyMap()): Map<RegisteredGesture, AirAction> {
        val bindings = linkedMapOf<RegisteredGesture, AirAction>()
        for (choice in choices.filter { it.existing == null }) {
            val pose = preferred[choice.action]?.takeIf { it in choice.available && it !in bindings }
                ?: choice.available.firstOrNull { it !in bindings }
            if (pose != null) bindings[pose] = choice.action
        }
        return bindings
    }
}
