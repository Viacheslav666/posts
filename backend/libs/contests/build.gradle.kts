plugins {
    id("posts.java-conventions")
}

dependencies {
    api(project(":libs:common"))

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core")
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}
