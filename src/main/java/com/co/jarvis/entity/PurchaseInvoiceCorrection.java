package com.co.jarvis.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Registro (embebido en la factura) de una corrección de datos que no afectan inventario:
 * encabezado (número, fecha, proveedor, tipo de pago), flete por unidad y, por ítem,
 * costo unitario, % IVA y si aplica flete.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PurchaseInvoiceCorrection {
    private OffsetDateTime timestamp;
    private String userId;
    private String userName;
    private String reason;
    private BigDecimal previousTotal;
    private BigDecimal newTotal;
    private String previousPaymentStatus;
    private String newPaymentStatus;
    @Builder.Default
    private List<Change> changes = new ArrayList<>();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Change {
        /** Campo: invoiceNumber, invoiceDate, supplier, paymentType, freightRate, unitCost, vatRate, applyFreight */
        private String field;
        /** Índice del ítem (null para campos del encabezado) */
        private Integer itemIndex;
        /** Descripción del ítem (null para campos del encabezado) */
        private String itemDescription;
        private String oldValue;
        private String newValue;
    }
}
