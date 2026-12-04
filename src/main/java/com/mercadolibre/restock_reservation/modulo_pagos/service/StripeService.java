package com.mercadolibre.restock_reservation.modulo_pagos.service;

import com.stripe.Stripe;
import com.stripe.exception.ApiConnectionException;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import com.stripe.param.RefundCreateParams;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * Envoltorio chico sobre el SDK de Stripe.
 * PagoService es el único que lo usa: el resto del sistema no conoce Stripe.
 */
@Service
public class StripeService {

    @Value("${stripe.api.key}")
    private String stripeApiKey;

    @PostConstruct
    public void init() {
        Stripe.apiKey = stripeApiKey;
    }

    public PaymentIntent crearPago(Long reservaId, BigDecimal monto,
                                   String moneda, String claveIdempotencia,
                                   String tarjeta) throws StripeException {
        long montoEnCentavos = monto.multiply(BigDecimal.valueOf(100)).longValue();

        PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
                .setAmount(montoEnCentavos)
                .setCurrency(moneda)
                .setDescription("Pago Reserva ID: " + reservaId)
                .setPaymentMethod(resolverPaymentMethod(tarjeta))
                .setConfirm(true)
                .setAutomaticPaymentMethods(
                        PaymentIntentCreateParams.AutomaticPaymentMethods.builder()
                                .setEnabled(true)
                                .setAllowRedirects(
                                        PaymentIntentCreateParams.AutomaticPaymentMethods.AllowRedirects.NEVER)
                                .build())
                .build();

        // La misma clave de idempotencia evita cobrar dos veces si se reintenta.
        RequestOptions options = RequestOptions.builder()
                .setIdempotencyKey(claveIdempotencia)
                .build();

        return PaymentIntent.create(params, options);
    }

    /**
     * Traduce el token cosmético del demo a un PaymentMethod de prueba de
     * Stripe. Así se pueden mostrar los casos de rechazo y de pasarela caída
     * sin cambiar el resto del flujo.
     */
    private String resolverPaymentMethod(String tarjeta) throws ApiConnectionException {
        if (tarjeta == null) {
            return "pm_card_visa";
        }

        String token = tarjeta.trim().toLowerCase();
        if (token.contains("gatewaydown") || token.contains("pasarela-caida")) {
            throw new ApiConnectionException("Pasarela de pago no disponible (simulación)");
        }
        if (token.contains("chargedeclined") || token.contains("sin-fondos")) {
            return "pm_card_chargeDeclinedInsufficientFunds";
        }
        return "pm_card_visa";
    }

    public Refund reembolsar(String paymentIntentId, BigDecimal monto,
                             String claveIdempotencia) throws StripeException {
        long montoEnCentavos = monto.multiply(BigDecimal.valueOf(100)).longValue();

        RefundCreateParams params = RefundCreateParams.builder()
                .setPaymentIntent(paymentIntentId)
                .setAmount(montoEnCentavos)
                .build();

        RequestOptions options = RequestOptions.builder()
                .setIdempotencyKey(claveIdempotencia)
                .build();

        return Refund.create(params, options);
    }
}
