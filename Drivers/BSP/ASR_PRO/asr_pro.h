#ifndef __ASR_PRO_H__
#define __ASR_PRO_H__

#include <stdio.h>
#include "main.h"

#define ASR_PRO_UART USART3
#define ASR_PRO_UART_IRQ USART3_IRQn
#define ASR_PRO_UART_IRQHANDLER USART3_IRQHandler

#define ASR_PRO_UART_TX_PIN GPIO_PIN_10
#define ASR_PRO_UART_TX_PORT GPIOB
#define ASR_PRO_UART_RX_PIN GPIO_PIN_11
#define ASR_PRO_UART_RX_PORT GPIOB

void ASR_PRO_Init(uint32_t sclk, uint32_t baudrate);

#endif