package solutpdf.desktop

import androidx.compose.ui.window.application
import solutpdf.desktop.ui.App
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.isNotEmpty()) {
        exitProcess(Cli.run(args))
    }
    application {
        App(onExit = ::exitApplication)
    }
}
