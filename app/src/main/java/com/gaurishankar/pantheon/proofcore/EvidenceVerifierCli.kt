package com.gaurishankar.pantheon.proofcore

import java.nio.file.Paths
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.size != 1) {
        System.err.println("Usage: pantheon-evidence-verifier <bundle.zip>")
        exitProcess(2)
    }
    val result = EvidenceVerifier.verify(Paths.get(args[0]))
    println(
        "valid=${result.valid} events=${result.verifiedEvents} " +
            "chain=${result.chainValid} signature=${result.signatureValid} " +
            "manifestPresent=${result.coverageManifestPresent} " +
            "manifest=${result.coverageManifestValid} semanticGrade=${result.semanticGradeValid} " +
            "grade=${result.proofGrade.name}"
    )
    result.errors.forEach { System.err.println("ERROR $it") }
    exitProcess(if (result.valid) 0 else 1)
}
