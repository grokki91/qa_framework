/** Все элементы бухгалтерии лежат в одном пространстве имён. JAXB умеет узнавать его только отсюда. */
@XmlSchema(namespace = Billing.NAMESPACE, elementFormDefault = XmlNsForm.QUALIFIED)
package qa.shop.billing;

import jakarta.xml.bind.annotation.XmlNsForm;
import jakarta.xml.bind.annotation.XmlSchema;
