FROM eclipse-temurin:17-jre
WORKDIR /app
COPY target/biovultus-backend-0.0.1-SNAPSHOT.jar app.jar
RUN mkdir -p /opt/biovultus/models
COPY src/main/resources/models/adaface_ir_101.onnx /opt/biovultus/models/adaface_ir_101.onnx
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-jar", "app.jar"]
