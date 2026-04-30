#ifndef __UART_H
#define __UART_H

#include "main.h"

#define SYS_UART  USART1
#define SYS_UART_TX_PORT    GPIOA
#define SYS_UART_TX_GPIO    GPIO_PIN_9
#define SYS_UART_RX_PORT    GPIOA
#define SYS_UART_RX_GPIO    GPIO_PIN_10
#define SYS_UART_CLOCK              RCC->APB2ENR |= RCC_APB2ENR_USART1EN
#define SYS_UART_GPIO_CLOCK         RCC->APB2ENR |= RCC_APB2ENR_IOPAEN


#define SYS_UART_IRQn       USART1_IRQn
#define SYS_UART_IRQHandler                 USART1_IRQHandler

#define UART_RX_DMA_BUF_SIZE  128

void System_UartInit(uint32_t sclk, uint32_t baudrate);
void Uart_SendChar(USART_TypeDef * USART,char data);
void USART1_DMA_Init(void);
void a_printf(const char *format, ...);

#endif

