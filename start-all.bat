@echo off
setlocal
set "PROJECT_DIR=%~dp0"
pushd "%PROJECT_DIR%"

if not defined JWT_SECRET (
    echo JWT_SECRET must be set to a strong secret of at least 32 characters before startup.
    popd
    exit /b 1
)

echo ========================================================
echo        Starting BidMesh Event-Driven Microservices
echo ========================================================

echo 1. Starting Infrastructure, Bidding Instances, and Load Balancer...
docker compose up -d --build

powershell -NoProfile -Command "Start-Sleep -Seconds 5"

echo 2. Starting Auth Service (Port 8081 - DB: bidmesh_auth)...
start "BidMesh Auth Service (:8081)" /D "%PROJECT_DIR%" "%ComSpec%" /k ""%PROJECT_DIR%mvnw.cmd" -pl bidmesh-auth-service spring-boot:run"

echo 3. Starting Catalog Service (Port 8082 - DB: bidmesh_catalog)...
start "BidMesh Catalog Service (:8082)" /D "%PROJECT_DIR%" "%ComSpec%" /k ""%PROJECT_DIR%mvnw.cmd" -pl bidmesh-catalog-service spring-boot:run"

echo 4. Starting API Gateway (Port 9000, Bidding LB: 8085)...
start "BidMesh Gateway (:9000)" /D "%PROJECT_DIR%" "%ComSpec%" /k ""%PROJECT_DIR%mvnw.cmd" -pl gateway spring-boot:run"

echo 5. Starting React Frontend (Port 3000)...
start "BidMesh UI (:3000)" /D "%PROJECT_DIR%bidmesh-ui" "%ComSpec%" /k "npm run dev"

echo ========================================================
echo Startup commands sent. Check each service window for readiness.
echo UI: http://localhost:3000
echo Gateway: http://localhost:9000
echo Bidding instances: 2 behind http://localhost:8085
echo ========================================================
popd
endlocal
