package com.mercadolibre.restock_reservation.modulo_pagos.soap;

import com.mercadolibre.restock_reservation.modulo_pagos.service.PagoService;
import com.mercadolibre.restock_reservation.modulo_pagos.soap.dto.ProcesarPagoRequest;
import com.mercadolibre.restock_reservation.modulo_pagos.soap.dto.ProcesarPagoResponse;
import com.mercadolibre.restock_reservation.shared.model.EstadoPago;
import com.mercadolibre.restock_reservation.shared.model.Pago;

import org.springframework.web.server.ResponseStatusException;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;

@Endpoint
public class PagoSoapEndpoint {

    private static final String NAMESPACE_URI = "http://mercadolibre.com/pagos";
    private final PagoService pagoService;

    public PagoSoapEndpoint(PagoService pagoService) {
        this.pagoService = pagoService;
    }

    @PayloadRoot(namespace = NAMESPACE_URI, localPart = "procesarPagoRequest")
    @ResponsePayload
    public ProcesarPagoResponse procesarPago(@RequestPayload ProcesarPagoRequest request) {
        ProcesarPagoResponse response = new ProcesarPagoResponse();

        try {
            Pago pago = pagoService.procesarPago(
                    request.getReservaId(),
                    request.getClaveIdempotencia(),
                    request.getTarjeta()
            );

            boolean aprobado = pago.getEstado() == EstadoPago.CONFIRMADO;
            response.setEstado(aprobado ? "APROBADO" : "RECHAZADO");
            response.setCodigoTransaccion(pago.getTransaccionExternaId());
            response.setMensaje(aprobado
                    ? "Pago procesado exitosamente."
                    : "El pago fue rechazado.");
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().is5xxServerError()) {
                // Mule interpreta el error como pasarela caída y responde 503.
                throw e;
            }
            response.setEstado("RECHAZADO");
            response.setCodigoTransaccion("TXN-RECHAZADO");
            response.setMensaje(e.getReason() != null ? e.getReason() : "El pago fue rechazado.");
        } catch (Exception e) {
            response.setEstado("RECHAZADO");
            response.setCodigoTransaccion("TXN-ERROR");
            response.setMensaje("Error: " + e.getMessage());
        }

        return response;
    }
}
