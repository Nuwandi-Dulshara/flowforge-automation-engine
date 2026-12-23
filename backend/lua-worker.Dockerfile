FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
COPY target/flowforge-0.1.0.jar /worker/flowforge.jar
USER 65532:65532
ENTRYPOINT ["java","-Xmx48m","-Xss256k","-XX:ActiveProcessorCount=1","-Dloader.main=com.flowforge.execution.lua.LuaWorkerMain","-cp","/worker/flowforge.jar","org.springframework.boot.loader.launch.PropertiesLauncher"]
