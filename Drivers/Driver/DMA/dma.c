#include "dma.h"
#include "uart.h"

extern uint8_t uart_rx_dma_buf[];

void DMA1_Channel5_Init(void)
{
//    RCC->AHBENR |= RCC_AHBENR_DMA1EN;     /* 使能DMA1时钟 */
//    DMA1_Channel5->CCR = 0; /* 禁用DMA1通道5 */
//    DMA1_Channel5->CCR |=  DMA_CCR_MINC ;    /* 设置DMA1通道5为从外设到内存 */
//    DMA1_Channel5->CCR |=  DMA_CCR_CIRC ;    /* 设置DMA1通道5为从外设到内存 */
//    DMA1_Channel5->CPAR = (uint32_t)&(SYS_UART->DR);    /* 设置DMA1通道5的传输目标地址为串口数据寄存器 */
//    DMA1_Channel5->CMAR = (uint32_t)uart_rx_dma_buf; /* 设置DMA1通道5的传输源地址为uart_rx_dma_buf */
//    DMA1_Channel5->CNDTR = UART_RX_DMA_BUF_SIZE;    /* 设置DMA1通道5的传输数据量为UART_RX_DMA_BUF_SIZE */
//    DMA1_Channel5->CCR |= DMA_CCR_EN; /* 使能DMA1通道5 */
//	//SYS_UART->CR1 |= USART_CR3_DMAR;
}
