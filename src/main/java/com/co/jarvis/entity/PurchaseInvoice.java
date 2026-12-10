package com.co.jarvis.entity;

import com.co.jarvis.enums.EPaymentType;
import com.co.jarvis.enums.EPurchaseInvoiceStatus;
import jakarta.persistence.Id;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

@NoArgsConstructor
@AllArgsConstructor
@Builder
@Data
@Document(collection = "PURCHASE_INVOICES")
public class PurchaseInvoice {

    @Id
    private String id;
    
    @Field("invoice_number")
    private String invoiceNumber;
    
    @Field("supplier")
    private SupplierRef supplier;
    
    @Field("invoice_date")
    private LocalDate invoiceDate;
    
    @Field("payment_type")
    private EPaymentType paymentType;
    
    @Field("date")
    private OffsetDateTime date;
    
    @Field("items")
    private List<PurchaseInvoiceItem> items;
    
    @Field("subtotal")
    private BigDecimal subtotal;
    
    @Field("total_vat")
    private BigDecimal totalVat;
    
    @Field("freight_rate")
    private BigDecimal freightRate;
    
    @Field("freight_cost")
    private BigDecimal freightCost;
    
    @Field("total_amount")
    private BigDecimal totalAmount;
    
    @Field("status")
    private EPurchaseInvoiceStatus status;
    
    @Field("creation_user")
    private User creationUser;
    
    @Field("created_at")
    private OffsetDateTime createdAt;
    
    @Field("updated_at")
    private OffsetDateTime updatedAt;

    @Field("payment_status")
    @Builder.Default
    private String paymentStatus = "PENDIENTE"; // PENDIENTE | PARCIAL | PAGADO | SOBREPAGADO

    @Field("total_paid")
    @Builder.Default
    private BigDecimal totalPaid = BigDecimal.ZERO;

    /**
     * Monto que se dio por pagado al arrancar la vinculación pago-factura
     * (script de corte). Se suma a los pagos vinculados al calcular total_paid.
     */
    @Field("legacy_paid_amount")
    private BigDecimal legacyPaidAmount;
    @Field("linked_payments")
    @Builder.Default
    private List<LinkedPayment> linkedPayments = new ArrayList<>();

    /** Historial de correcciones (datos que no afectan inventario) */
    @Field("corrections")
    @Builder.Default
    private List<PurchaseInvoiceCorrection> corrections = new ArrayList<>();
}
