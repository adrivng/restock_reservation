# Restock Reservation System — Guía de ejecución

Sistema de reservas con reposición de stock (Spring Boot + RabbitMQ + Mule 4 + Stripe). Esta es la guía paso a paso.

| Componente | Puerto |
|---|---|
| Spring Boot (API, SOAP y panel web) | 8080 |
| Mule 4 | 8081 |
| PostgreSQL | 5432 |
| RabbitMQ (consola web: `guest` / `guest`) | 5672 / 15672 |

## Requisitos

- **JDK 21** y **Git**
- **Docker Desktop**
- **Anypoint Studio 7.x** (se desarrolló con 7.26; trae el runtime Mule 4.9 y usa JDK 17)
- **Clave secreta de Stripe en modo de prueba** (`sk_test_...`): *Developers → API keys*.

## Ejecución

> Nota: **Se debe arrancar primero Spring antes de Mule**.

### 1. Clonar

```bash
git clone https://github.com/adrivng/restock_reservation.git
cd restock_reservation
```

### 2. Crear el archivo `.env`

En la raíz del proyecto (junto a `pom.xml`), con exactamente este nombre:

```
USERNAME_DB=postgres
PASSWORD_DB=postgres
STRIPE_API_KEY=sk_test_CLAVE_DE_STRIPE
```

### 3. Levantar PostgreSQL y RabbitMQ

```bash
docker compose -f mule_artifact/docker-compose.yml up -d
```

Espere unos 10 segundos. `docker ps` debe mostrar `restock-postgres` y `restock-rabbitmq` en estado `Up`.

### 4. Iniciar Spring Boot

Desde la raíz del proyecto dentro de Spring Tools:

```bash
Clic derecho a stock-reservation -> Run as -> Spring Boot App
```

La primera vez descarga dependencias (varios minutos).

### 5. Crear las colas de Mule en RabbitMQ

Se hace una sola vez. Abra <http://localhost:15672> → **Queues and Streams** → **Add a new queue** (tipo *Classic*, *Durable*).

**Cola `mule.eventos.queue`**: dentro de ella, en *Bindings*, agregue desde el exchange `restock.exchange` estas *Routing key* (una por una):
`mule.pago.resultado`, `reserva.#`, `stock.#`, `plazo.#`, `reembolso.#`

**Cola `mule.pagos.errores.queue`**: un solo binding desde `restock.exchange` con la routing key `mule.pago.error`.

### 6. Ejecutar Mule en Anypoint Studio

1. **File → Import → Anypoint Studio → Packaged mule application (.jar)**.
2. Seleccione `mule_artifact/restock-mule-integration.jar`.
3. Clic derecho en el proyecto → **Run As → Mule Application**.
4. Esperar `DEPLOYED` en la consola.

### 7. Crear los datos de prueba (una sola vez)

La base arranca vacía. Ejecute en este orden (el panel espera comprador `id 2` y productos `id 1` y `2`):

**PowerShell:**

```powershell
$A = "http://localhost:8080/api/v1/admin"
function Post($ruta, $json) {
  Invoke-RestMethod -Method Post -Uri "$A/$ruta" -ContentType "application/json; charset=utf-8" -Body ([System.Text.Encoding]::UTF8.GetBytes($json))
}
Post "categorias" '{"nombre":"General"}'
Post "usuarios"   '{"nombre":"Vendedor","email":"vendedor@gmail.com","rol":"VENDEDOR"}'
Post "usuarios"   '{"nombre":"Cliente","email":"cliente@gmail.com","rol":"COMPRADOR"}'
Post "productos"  '{"vendedorId":1,"categoriaId":1,"titulo":"Zapatillas Urbanas Edición Limitada","precio":100,"limiteUnidades":5,"minutosParaPagar":10}'
Post "productos"  '{"vendedorId":1,"categoriaId":1,"titulo":"Gorra Colección Oficial","precio":50,"limiteUnidades":5,"minutosParaPagar":10}'
```

Cada llamada responde con un JSON con su `id`. No se tiene que repetir.

## Demo

Abra **<http://localhost:8080/demo.html>** (si se ve una versión antigua, `Ctrl + F5`) y deje a la vista la consola de Mule.

1. Elija *Zapatillas*, cantidad `2` → **Reservar ahora**. Aparece el checkout con S/ 200.00 y un temporizador. Mule muestra la notificación `reserva.creada`.
2. Con **Visa terminada en 4242**, pulse **Pagar**. Resultado: "¡Pago aprobado!" (la primera vez tarda unos segundos). El cobro aparece en Stripe, en *Payments* (modo prueba).
4. Para ver un rechazo: nueva reserva y pagar con **Tarjeta sin fondos (Simular rechazo)**. Ya con eso aparecerá una respuesta HTTP 400 y que no se pudo procesar el pago.

## Reiniciar

Detenga Spring y Mule, y ejecute:

```bash
docker compose -f mule_artifact/docker-compose.yml down -v
docker compose -f mule_artifact/docker-compose.yml up -d
```

Luego se hace de nuevo los pasos del 4 a 7. El `-v` es para borrar las bases de datos y las colas.

## Algunos problemas (soluciones)

| Síntoma | Solución |
|---|---|
| Spring: `password authentication failed for user "${USERNAME_DB}"` | No se leyó el `.env`: debe estar en la raíz y con esos tres nombres. Reinicie Spring |
| Spring: errores `column ... does not exist` o `contains null values` | La base es de una versión anterior. Use "Empezar de cero" |
| Mule falla al arrancar | Spring no está levantado, o faltan las colas del paso 5 |
| No salen notificaciones en la consola de Mule | En RabbitMQ, `mule.eventos.queue` debe tener consumidores (> 0) y sus 5 bindings |
| Al pagar: `503 ... No se pudo contactar la pasarela de pago` | Clave de Stripe inválida o sin internet. Revise `STRIPE_API_KEY` (`sk_test_...`, sin comillas) y reinicie Spring |
| Al pagar, error de red en el navegador | Mule no está levantado (puerto 8081) |
| "No se pudo reservar … Ya tienes N unidades activas" | Máximo 5 unidades activas por producto y comprador |
| "La reserva ya no está pendiente de pago" | La reserva expiró (10 min). Tiene que generar otra. |
