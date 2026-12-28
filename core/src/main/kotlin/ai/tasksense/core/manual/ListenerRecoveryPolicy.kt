package ai.tasksense.core.manual

object ListenerRecoveryPolicy {
    fun shouldRequest(loaded:Boolean,captureEnabled:Boolean,authorized:Boolean,connected:Boolean,
        nowElapsed:Long,lastAttemptElapsed:Long):Boolean = loaded&&captureEnabled&&authorized&&!connected&&
        (lastAttemptElapsed==0L||nowElapsed-lastAttemptElapsed>=60_000L)
}
