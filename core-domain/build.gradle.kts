plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(kotlin("test-junit"))
}

tasks.test {
    useJUnit()
    val reconciliation = rootProject.file("testdata/golden-customer-assessment/reconciliation")
    inputs.dir(reconciliation)
    systemProperty("atlas.reconciliation.fixture", reconciliation.absolutePath)
    environment("RESEARCH_PCAP_DIR", rootProject.file("testdata/research").absolutePath)
}
