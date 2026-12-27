package tv.withaibuild.customiuizer.mods.utils

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Member

/**
 * Before/after callback semantics on the native API 102 interceptor chain.
 *
 * The adapter deliberately keeps the callback behavior used by the Android 14
 * codebase, including mutable arguments, early return/throw and after-hook exception recovery.
 */
class HookerClassHelper private constructor() {

    interface BeforeMethodCallback {
        fun beforeHook(callback: BeforeHookCallback)
    }

    interface AfterMethodCallback {
        fun afterHook(callback: AfterHookCallback)
    }

    /** One invocation owns the receiver, mutable arguments and outcome across both phases. */
    sealed interface AfterHookCallback {
        val isSkipped: Boolean
        fun getMember(): Member
        fun getThisObject(): Any?
        fun getArgs(): Array<Any?>
        fun getArg(index: Int): Any?
        fun getResult(): Any?
        fun setResult(result: Any?)
        fun getThrowable(): Throwable?
        fun setThrowable(throwable: Throwable)
    }

    class BeforeHookCallback internal constructor(private val chain: XposedInterface.Chain) : AfterHookCallback {
        private companion object {
            val EMPTY_ARGS = emptyArray<Any?>()
        }

        private var args: Array<Any?>? = null
        // A Throwable can also be a normal return value.
        private var outcome: Any? = null
        private var failed = false
        internal var skipped = false
            private set
        internal val result: Any? get() = if (failed) null else outcome

        override fun getMember(): Member = chain.executable
        override fun getThisObject(): Any? = chain.thisObject

        override fun getArgs(): Array<Any?> {
            if (args == null) {
                val argList: List<Any?> = chain.getArgs()
                args = if (argList.isEmpty()) EMPTY_ARGS else argList.toTypedArray()
            }
            return args!!
        }

        /**
         * Reads one argument without materializing the argument array.
         *
         * Calling [getArgs] copies the whole argument list, and [intercept] must then hand that
         * copy to `Chain.proceed(args)`, which re-marshals every argument — including unboxing
         * each primitive. A hook that only inspects arguments should use this instead so the
         * chain continues through the zero-copy `Chain.proceed()`.
         *
         * Use [getArgs] only when the hook rewrites an argument.
         */
        override fun getArg(index: Int): Any? {
            val materialized = args
            return if (materialized != null) materialized[index] else chain.getArg(index)
        }

        internal fun proceedUnlessSkipped() {
            if (skipped) {
                getThrowable()?.let { FatalErrors.unwrapAndRethrowIfFatal(it) }
                return
            }
            val rewritten = args
            try {
                outcome = if (rewritten == null) chain.proceed() else chain.proceed(rewritten)
                failed = false
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                setThrowable(t)
            }
        }

        internal fun resultOrThrow(): Any? {
            if (failed) throw outcome as Throwable
            return outcome
        }

        fun returnAndSkip(returnValue: Any?) {
            skipped = true
            setResult(returnValue)
        }

        fun throwAndSkip(throwable: Throwable) {
            skipped = true
            setThrowable(throwable)
        }

        override val isSkipped: Boolean get() = skipped
        override fun getResult(): Any? = result
        override fun setResult(result: Any?) {
            outcome = result
            failed = false
        }

        override fun getThrowable(): Throwable? = if (failed) outcome as Throwable else null
        override fun setThrowable(throwable: Throwable) {
            outcome = throwable
            failed = true
        }
    }

    open class MethodHook : BeforeMethodCallback, AfterMethodCallback, XposedInterface.Hooker {
        @JvmField
        val mPriority: Int

        @JvmField
        var mIsReturnConstant = false

        @JvmField
        var mReturnConstantValue: Any? = null

        constructor() : this(XposedInterface.PRIORITY_DEFAULT)

        constructor(priority: Int) {
            mPriority = priority
        }

        @Throws(Throwable::class)
        open override fun intercept(chain: XposedInterface.Chain): Any? {
            if (mIsReturnConstant) return mReturnConstantValue

            val callback = BeforeHookCallback(chain)
            beforeHook(callback)
            callback.proceedUnlessSkipped()
            afterHook(callback)
            return callback.resultOrThrow()
        }

        final override fun beforeHook(callback: BeforeHookCallback) {
            try {
                before(callback)
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                XposedHelpers.log(t)
            }
        }

        final override fun afterHook(callback: AfterHookCallback) {
            try {
                after(callback)
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                XposedHelpers.log(t)
            }
        }

        @Throws(Throwable::class)
        protected open fun before(callback: BeforeHookCallback) {
        }

        @Throws(Throwable::class)
        protected open fun after(callback: AfterHookCallback) {
        }
    }

    interface CustomMethodUnhooker {
        fun unhook()
    }

    companion object {
        /** Skips the hooked method and returns `null`.  */
        @JvmField
        val DO_NOTHING: MethodHook = object : MethodHook(XposedInterface.PRIORITY_HIGHEST) {
            init {
                mIsReturnConstant = true
                mReturnConstantValue = null
            }
        }

        /** Creates a highest-priority callback which always returns the supplied value.  */
        @JvmStatic
        fun returnConstant(result: Any?): MethodHook = returnConstant(XposedInterface.PRIORITY_HIGHEST, result)

        /** Creates a callback which always returns the supplied value at the requested priority.  */
        @JvmStatic
        fun returnConstant(priority: Int, result: Any?): MethodHook {
            return object : MethodHook(priority) {
                init {
                    mIsReturnConstant = true
                    mReturnConstantValue = result
                }
            }
        }
    }
}
